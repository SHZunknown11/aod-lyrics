package dev.aodlyrics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock

// v2: "low" importance counts as a silent notification, and Android 16 / ColorOS hide
// silent notifications on the lock screen. Default importance, but with no sound.
const val LYRICS_CHANNEL = "lyrics_v2"

fun createLyricsChannel(ctx: Context) {
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.deleteNotificationChannel("lyrics")
    nm.createNotificationChannel(
        NotificationChannel(LYRICS_CHANNEL, "Lyrics", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "The current lyric line"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
    )
}

fun openAppIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
    ctx, 0,
    Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
)

/** Big text (current line) + small text (next line or song) for whichever display is active. */
fun lineTexts(np: NowPlaying): Pair<String, String> {
    val lyrics = LyricsState.lyrics
    val songInfo = "${np.title} • ${np.artist}"
    val (big, small) = when {
        lyrics == null -> np.title to LyricsState.status
        !lyrics.isSynced -> np.title to "Lyrics aren't synced for this song"
        else -> {
            val current = LyricsState.currentLine ?: "♪"
            val sub = if (Prefs.showNextLine) LyricsState.nextLine ?: songInfo else songInfo
            current to sub
        }
    }
    return if (LyricsState.isPlaying) big to small else "⏸ $big" to small
}

/** Method A: an ordinary silent notification whose title is the current line. */
class NotificationDisplay(private val ctx: Context) {
    companion object { const val ID = 10 }

    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private var shown = false

    fun update() {
        val np = LyricsState.nowPlaying ?: return clear()
        val (big, small) = lineTexts(np)
        val n = Notification.Builder(ctx, LYRICS_CHANNEL)
            .setGroup("lyrics_line") // kept apart, or Android 16 bundles and silences them
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(big)
            .setContentText(small)
            .setContentIntent(openAppIntent(ctx))
            .setOngoing(LyricsState.isPlaying)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(LyricsState.accent)
            .setLargeIcon(LyricsState.art)
            .build()
        nm.notify(ID, n)
        shown = true
    }

    fun clear() {
        if (shown) nm.cancel(ID)
        shown = false
    }
}

/**
 * Method B: our own media player card whose "song title" is the current line.
 * Buttons on it control YouTube Music. May clash with YouTube Music's own card.
 */
class MediaTitleDisplay(private val ctx: Context, private val controller: () -> MediaController?) {
    companion object {
        const val ID = 11
    }

    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private var session: MediaSession? = null
    private var silence: android.media.AudioTrack? = null

    /**
     * Loops a short buffer of zeros. No audio focus is requested, so the real music keeps
     * playing; the mixer is already running for it, so this costs next to nothing.
     */
    private fun startSilence() {
        if (silence != null) return
        val rate = 8000
        val frames = rate / 2
        val track = android.media.AudioTrack.Builder()
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                android.media.AudioFormat.Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(android.media.AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(frames * 2)
            .build()
        track.write(ShortArray(frames), 0, frames)
        track.setLoopPoints(0, frames, -1)
        track.setVolume(0f)
        track.play()
        silence = track
    }

    private fun stopSilence() {
        silence?.run { runCatching { stop() }; release() }
        silence = null
    }

    /**
     * What the phone's AOD and lock-screen player show, as (title, artist).
     * ColorOS's AOD prints "artist  title" on one line and cuts it at about 25 characters, so the
     * important text goes in the ARTIST field: the current lyric piece, or the next turn while
     * navigating. On the lock-screen card that reads naturally too: song name, lyric under it.
     */
    private fun aodTexts(np: NowPlaying?): Pair<String, String> {
        if (NavState.shown()) return NavState.text to NavState.title
        if (np == null) return "" to ""
        val lyrics = LyricsState.lyrics
        if (lyrics == null || !lyrics.isSynced) return np.title to np.artist
        val piece = LyricsState.aodSegments.getOrNull(LyricsState.aodIndex)?.text?.ifBlank { "♪" } ?: "♪"
        return np.title to piece
    }

    fun update() {
        val np = LyricsState.nowPlaying
        val nav = NavState.shown()
        if (np == null && !nav) return clear()
        val s = session ?: MediaSession(ctx, "AodLyrics").also {
            it.setCallback(object : MediaSession.Callback() {
                override fun onPlay() { controller()?.transportControls?.play() }
                override fun onPause() { controller()?.transportControls?.pause() }
                override fun onSkipToNext() { controller()?.transportControls?.skipToNext() }
                override fun onSkipToPrevious() { controller()?.transportControls?.skipToPrevious() }
                override fun onSeekTo(pos: Long) { controller()?.transportControls?.seekTo(pos) }
            })
            it.isActive = true
            session = it
        }

        val (big, small) = aodTexts(np) // title, artist
        val playing = LyricsState.isPlaying || nav
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, big)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, small)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, np?.title ?: "Directions")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, if (nav) 0L else np?.durationMs ?: 0L)
                .build()
        )
        val real = controller()?.playbackState
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    if (nav) 0L else real?.position ?: 0L,
                    if (nav) 0f else real?.playbackSpeed ?: 1f,
                    real?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime()
                )
                .build()
        )
        val n = Notification.Builder(ctx, LYRICS_CHANNEL)
            .setGroup("lyrics_line") // kept apart, or Android 16 bundles and silences them
            .setSmallIcon(if (nav) R.drawable.ic_nav else R.drawable.ic_note)
            .setContentTitle(big)
            .setContentText(small)
            .setContentIntent(openAppIntent(ctx))
            .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken))
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
        nm.notify(ID, n)
        // The system shows the player that is actually playing sound in the AOD, so while ours is
        // showing something we play inaudible silence. The real music keeps its audio focus.
        if (playing) startSilence() else stopSilence()
    }

    fun clear() {
        stopSilence()
        val s = session ?: return
        nm.cancel(ID)
        s.isActive = false
        s.release()
        session = null
    }
}
