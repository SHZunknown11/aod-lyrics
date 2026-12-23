package dev.aodlyrics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Follows the music player and shows the right lyric line at the right time.
 *
 * Battery: nothing polls. We wake up only when the player reports a change
 * (new song, pause, seek) and once per lyric line, using a timer set for the
 * exact moment the next line starts.
 */
class LyricsEngine(private val ctx: Context, private val component: ComponentName) {

    companion object {
        const val YT_MUSIC = "com.google.android.apps.youtube.music"
        const val SPOTIFY = "com.spotify.music"
        /** The music apps followed when "only music apps" is on. */
        val MUSIC_APPS = setOf(YT_MUSIC, SPOTIFY)
        const val FULLSCREEN_ID = 12

        /**
         * Set when the page closed by itself (pocket, lying still, sleep timer) or was dismissed.
         * It then stays away until the person uses the phone again, so it doesn't pop back up
         * every time the screen times out.
         */
        @Volatile var suppressed = false

        /** When the phone was last unlocked (for the sleep timer). */
        @Volatile var lastUnlockAt = SystemClock.elapsedRealtime()
        private const val FULLSCREEN_CHANNEL = "aod_launcher"
        private const val TAG = "AodLyrics"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val repo = LyricsRepository(ctx)
    private val notificationDisplay = NotificationDisplay(ctx)
    private val mediaDisplay = MediaTitleDisplay(ctx) { controller }
    private var screenReceiver: BroadcastReceiver? = null

    var controller: MediaController? = null
        private set

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> pickController(list) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = onMetadata()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            onPlayback()
            // Paused here, maybe already playing in the other app.
            if (!LyricsState.isPlaying && others.any { it.first.isPlaying }) pickController(activeSessions())
        }
        override fun onSessionDestroyed() {
            setController(null)
            pickController(activeSessions())
        }
    }

    /** The players we aren't following, watched so that starting one switches to it at once. */
    private var others: List<Pair<MediaController, MediaController.Callback>> = emptyList()

    private fun watchOthers(list: List<MediaController>) {
        others.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
        others = list.filter { it.sessionToken != controller?.sessionToken }.map { c ->
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = check()
                override fun onMetadataChanged(metadata: MediaMetadata?) = check()
                private fun check() {
                    // Android only reports players appearing or changing order, not every "play".
                    val now = controller
                    if (now == null || !now.hasSong || (c.isPlaying && !now.isPlaying)) pickController(activeSessions())
                }
            }
            c.registerCallback(cb, handler)
            c to cb
        }
    }

    private val MediaController.isPlaying get() = playbackState?.state == PlaybackState.STATE_PLAYING
    private val MediaController.hasSong get() = !metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()

    private val tick = Runnable { sync(false) }

    // ---- Lifecycle ---------------------------------------------------------------------

    fun start() {
        createLyricsChannel(ctx)
        nm.createNotificationChannel(
            NotificationChannel(FULLSCREEN_CHANNEL, "Fake AOD launcher", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Opens the lyrics page when the screen turns off (Fake AOD mode)"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, component, handler)
        } catch (e: SecurityException) {
            Log.w(TAG, "No notification access", e)
            LyricsState.status = "Notification access is off"
        }
        // If the app was closed mid-song last time, put the phone's AOD back first.
        if (!LyricsState.isPlaying) SystemAod.restore(ctx)
        pickController(activeSessions())
        registerScreenOff()
        Log.i(TAG, "Engine started")
    }

    fun stop() {
        runCatching { msm.removeOnActiveSessionsChangedListener(sessionsListener) }
        setController(null)
        watchOthers(emptyList())
        screenReceiver?.let { runCatching { ctx.unregisterReceiver(it) } }
        screenReceiver = null
        notificationDisplay.clear()
        mediaDisplay.clear()
        SystemAod.restore(ctx)
        LyricsState.changed()
        Log.i(TAG, "Engine stopped")
    }

    // ---- Which player to follow ------------------------------------------------------------

    private fun activeSessions(): List<MediaController> =
        try { msm.getActiveSessions(component) } catch (e: SecurityException) { emptyList() }

    private fun pickController(list: List<MediaController>?) {
        val candidates = list.orEmpty().filter {
            it.packageName != ctx.packageName && (!Prefs.onlyYouTubeMusic || it.packageName in MUSIC_APPS)
        }
        val best = candidates.firstOrNull { it.isPlaying && it.hasSong }
            ?: candidates.firstOrNull { it.sessionToken == controller?.sessionToken && it.hasSong }
            ?: candidates.firstOrNull { it.hasSong }
            ?: candidates.firstOrNull { it.isPlaying }
            ?: candidates.firstOrNull { it.sessionToken == controller?.sessionToken }
            ?: candidates.firstOrNull()
        if (best?.sessionToken != controller?.sessionToken) setController(best)
        watchOthers(candidates)
    }

    private fun setController(c: MediaController?) {
        controller?.unregisterCallback(callback)
        controller = c
        c?.registerCallback(callback, handler)
        Log.i(TAG, "Following: ${c?.packageName ?: "nothing"}")
        c?.playbackState?.customActions?.forEach { Log.i(TAG, "Player action: ${it.action} = ${it.name}") }
        onMetadata()
    }

    // ---- Song changes ----------------------------------------------------------------------

    private fun onMetadata() {
        val c = controller
        val md = c?.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        if (c == null || md == null || title.isBlank()) {
            handler.removeCallbacks(tick)
            LyricsState.nowPlaying = null
            LyricsState.lyrics = null
            LyricsState.aodSegments = emptyList()
            LyricsState.index = -1
            LyricsState.isPlaying = false
            SystemAod.onPlayback(ctx, false)
            LyricsState.status = if (c == null) "Waiting for music" else "Waiting for song info"
            LyricsState.art = null
            LyricsState.accent = DEFAULT_ACCENT
            refreshDisplays()
            return
        }
        val np = NowPlaying(
            packageName = c.packageName,
            title = title,
            artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
            album = md.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION),
            mediaId = md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
        )

        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (art != null && art !== LyricsState.art) {
            LyricsState.art = art
            LyricsState.accent = accentFrom(art)
        }

        val prev = LyricsState.nowPlaying
        if (prev != null && prev.songId == np.songId) {
            // Same song; YouTube Music often sends the duration a moment later.
            val durationArrived = prev.durationMs <= 0 && np.durationMs > 0
            LyricsState.nowPlaying = np
            if (durationArrived && LyricsState.lyrics == null) loadLyrics(np, false) else onPlayback()
            return
        }

        Log.i(TAG, "New song: '${np.title}' / '${np.artist}' (${np.durationMs} ms) id=${np.mediaId}")
        if (art == null) { LyricsState.art = null; LyricsState.accent = DEFAULT_ACCENT }
        LyricsState.nowPlaying = np
        LyricsState.lyrics = null
            LyricsState.aodSegments = emptyList()
        LyricsState.index = -1
        LyricsState.status = "Finding lyrics…"
        onPlayback()
        loadLyrics(np, false)
    }

    private fun loadLyrics(np: NowPlaying, force: Boolean) {
        repo.load(np, force) { lyrics, message ->
            if (LyricsState.nowPlaying?.songId != np.songId) return@load // song changed meanwhile
            Log.i(TAG, "Lyrics result: $message (${lyrics?.synced?.size ?: 0} lines)")
            LyricsState.lyrics = lyrics
            LyricsState.aodSegments = splitForAod(lyrics?.synced.orEmpty())
            LyricsState.aodIndex = -1
            LyricsState.status = message
            LyricsState.index = -1
            sync(true)
        }
    }

    /** Re-reads the current song's lyrics (e.g. after syncing them by hand). */
    fun reloadCurrent() {
        val np = LyricsState.nowPlaying ?: return
        loadLyrics(np, false)
    }

    fun searchAgain() {
        val np = LyricsState.nowPlaying ?: return
        LyricsState.lyrics = null
            LyricsState.aodSegments = emptyList()
        LyricsState.index = -1
        LyricsState.status = "Searching again…"
        refreshDisplays()
        loadLyrics(np, true)
    }

    // ---- Timing ----------------------------------------------------------------------------

    private fun onPlayback() {
        LyricsState.isPlaying = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        SystemAod.onPlayback(ctx, LyricsState.isPlaying)
        sync(true)
    }

    /** Current song position, worked out from the player's last report (no polling). */
    fun positionMs(): Long {
        val st = controller?.playbackState ?: return 0L
        if (st.state != PlaybackState.STATE_PLAYING) return st.position
        val elapsed = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
        return st.position + (elapsed * st.playbackSpeed).toLong()
    }

    private fun sync(forceRefresh: Boolean) {
        handler.removeCallbacks(tick)
        val np = LyricsState.nowPlaying
        val lines = LyricsState.lyrics?.synced
        if (np == null || lines.isNullOrEmpty()) {
            if (forceRefresh) refreshDisplays()
            return
        }
        val pos = positionMs() + Prefs.offsetFor(np.songId)
        val idx = lines.indexOfLast { it.timeMs <= pos }
        val segs = LyricsState.aodSegments
        val segIdx = segs.indexOfLast { it.timeMs <= pos }
        val changed = idx != LyricsState.index || segIdx != LyricsState.aodIndex
        LyricsState.index = idx
        LyricsState.aodIndex = segIdx
        if (changed || forceRefresh) refreshDisplays()

        if (!LyricsState.isPlaying) return
        // Wake up for whichever comes first: the next lyric line or the next AOD piece.
        val nextTime = listOfNotNull(lines.getOrNull(idx + 1)?.timeMs, segs.getOrNull(segIdx + 1)?.timeMs).minOrNull() ?: return
        val speed = controller?.playbackState?.playbackSpeed?.takeIf { it > 0f } ?: 1f
        val delay = ((nextTime - pos) / speed).toLong().coerceAtLeast(30L)
        handler.postDelayed(tick, delay + 15L)
    }

    fun nudgeOffset(deltaMs: Long) {
        val np = LyricsState.nowPlaying ?: return
        Prefs.setOffset(np.songId, if (deltaMs == 0L) 0L else Prefs.offsetFor(np.songId) + deltaMs)
        sync(true)
    }

    fun seekToLine(timeMs: Long) {
        val np = LyricsState.nowPlaying ?: return
        controller?.transportControls?.seekTo((timeMs - Prefs.offsetFor(np.songId)).coerceAtLeast(0L))
    }

    /** Asks the player to repeat the current song (YouTube Music: off -> all -> one). */
    fun setRepeatOne(triesLeft: Int = 3) {
        val c = controller ?: return
        val loop = c.playbackState?.customActions?.firstOrNull { it.action.contains("loop", true) || it.action.contains("repeat", true) }
        if (loop == null) { Log.w(TAG, "Player has no repeat action"); return }
        Log.i(TAG, "Repeat state: ${loop.name}")
        if (loop.name.toString().contains("one", true) || triesLeft <= 0) return
        c.transportControls.sendCustomAction(loop.action, null)
        handler.postDelayed({ setRepeatOne(triesLeft - 1) }, 900)
    }

    fun onSettingsChanged() {
        pickController(activeSessions())
        sync(true)
    }

    // ---- Output ----------------------------------------------------------------------------

    fun refreshNow() = refreshDisplays()

    private fun refreshDisplays() {
        if (FakeAodActivity.isShowing()) {
            // The lyrics page covers the AOD and lock screen: only the page needs updating.
            LyricsState.changed()
            return
        }
        // Directions go on the lyrics page; the AOD line carries them only when that page is off.
        if (Prefs.aodLine || (NavState.shown() && Prefs.showWhen == Prefs.PAGE_OFF)) {
            // The player card carries the lyric line (or directions) into the phone's AOD.
            notificationDisplay.clear()
            mediaDisplay.update()
        } else {
            mediaDisplay.clear()
            notificationDisplay.update()
        }
        LyricsState.changed()
    }

    /** Google Maps started/stopped navigating, or the next instruction changed. */
    fun onNavChanged() = refreshDisplays()

    private var ourWakeAt = 0L

    private fun registerScreenOff() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    // No delay: the sooner our page is up, the less of the phone's own AOD shows.
                    Intent.ACTION_SCREEN_OFF ->
                        if (Prefs.showWhen == Prefs.SHOW_ALWAYS) maybeLaunchFakeAod()
                    Intent.ACTION_SCREEN_ON -> {
                        val byUs = SystemClock.elapsedRealtime() - ourWakeAt < 4000
                        if (!byUs) suppressed = false // the person woke the phone
                        if (Prefs.showWhen == Prefs.SHOW_ON_WAKE && !byUs) {
                            // Give fingerprint/face unlock a moment; only show on the lock screen.
                            handler.postDelayed({ if (keyguardLocked()) maybeLaunchFakeAod() }, 250)
                        }
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        suppressed = false
                        lastUnlockAt = SystemClock.elapsedRealtime()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            ctx.registerReceiver(receiver, filter)
        }
        screenReceiver = receiver
    }

    private fun keyguardLocked() =
        ctx.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true

    /** True once the sleep timer has run out since the last unlock. */
    fun sleepTimerExpired(): Boolean {
        val min = Prefs.sleepTimerMin
        return min > 0 && SystemClock.elapsedRealtime() - lastUnlockAt > min * 60_000L
    }

    private fun maybeLaunchFakeAod() {
        if (Prefs.showWhen == Prefs.PAGE_OFF) return
        val music = LyricsState.isPlaying && LyricsState.lyrics?.isSynced == true
        if (!music && !NavState.shown()) return // directions alone are enough to show the page
        // The user pressed power while our page was showing: they want the screen really off.
        if (FakeAodActivity.wasJustShowing()) return
        if (suppressed || sleepTimerExpired()) return

        val intent = Intent(ctx, FakeAodActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val pending = PendingIntent.getActivity(
            ctx, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // A "full-screen" notification is the only way Android lets us open a page in the background.
        val n = Notification.Builder(ctx, FULLSCREEN_CHANNEL)
            // Its own group: Android 16 bundles an app's loose notifications and silences them, and a
            // silent one isn't allowed to open the page.
            .setGroup("lyrics_page")
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(LyricsState.nowPlaying?.title ?: "Lyrics")
            .setContentText(LyricsState.currentLine.orEmpty())
            .setCategory(Notification.CATEGORY_ALARM)
            .setFullScreenIntent(pending, true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setTimeoutAfter(10_000)
            .build()
        if (Prefs.showWhen == Prefs.SHOW_ALWAYS) ourWakeAt = SystemClock.elapsedRealtime()
        nm.notify(FULLSCREEN_ID, n)
        // If Android showed it as a pop-up instead of opening the page, don't leave it lying around.
        handler.postDelayed({ if (!FakeAodActivity.isShowing()) nm.cancel(FULLSCREEN_ID) }, 2500)
        Log.i(TAG, "Fake AOD requested")
    }
}
