package dev.aodlyrics

import android.app.Activity
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.TextUtils
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.animation.ObjectAnimator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import kotlin.math.abs
import kotlin.random.Random

/**
 * The lock-screen lyrics page. Black screen, white type, one motion: when the line changes,
 * the lyrics column glides up and the new line brightens. Between lines nothing moves, so
 * nothing is redrawn.
 *
 * Double-tap or swipe up to close. Also closes on unlock, in a pocket, or once the music
 * has been paused for 20 seconds.
 */
class FakeAodActivity : Activity() {

    companion object {
        @Volatile private var showing = false
        @Volatile private var hiddenAt = 0L

        /** True while the page is up, or if it was just closed (e.g. by the power button). */
        fun wasJustShowing() = showing || SystemClock.elapsedRealtime() - hiddenAt < 1500

        fun isShowing() = showing

        private const val GLIDE_MS = 450L
        private const val STILL_MS = 3 * 60_000L

        // Screen brightness by room light: as dim as still readable. Most of the battery
        // this page uses is the screen, and most listening is in dim rooms.
        private const val BRIGHTNESS_DARK = 0.012f   // < 5 lux: dark room, bed
        private const val BRIGHTNESS_DIM = 0.035f    // < 60 lux: evening indoors
        private const val BRIGHTNESS_INDOOR = 0.07f  // < 1000 lux: lit room
        private const val BRIGHTNESS_DAYLIGHT = 0.2f // daylight, so it can still be read
        private val GLIDE = PathInterpolator(0.2f, 0f, 0f, 1f)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val alwaysOn get() = Prefs.showWhen == Prefs.SHOW_ALWAYS

    private lateinit var content: LinearLayout
    private lateinit var viewport: ScrollView
    private var glide: ObjectAnimator? = null
    private lateinit var sheet: LinearLayout
    private lateinit var songTitle: TextView
    private lateinit var songArtist: TextView
    private lateinit var estimateNote: TextView
    private lateinit var header: LinearLayout
    private lateinit var lyricsArea: FrameLayout
    private lateinit var navPanel: LinearLayout
    private lateinit var navArrow: ImageView
    private lateinit var navTitle: TextView
    private lateinit var navDetail: TextView
    private lateinit var navEta: TextView
    private lateinit var navStatus: TextView
    private lateinit var map: RoadMapView
    private var navShown = false
    private var music = true

    private var rows: List<TextView> = emptyList()
    /** For each lyric line: the row that shows it, or -1 for blank (instrumental) lines. */
    private var rowOfLine = IntArray(0)
    private var shownLyrics: Lyrics? = null
    private var shownStatus: String? = null
    private var shownSongId: String? = null
    private var shownIndex = Int.MIN_VALUE
    private var pausedSince = 0L

    private val stateListener: () -> Unit = { render(animate = true) }

    // ---- Lifecycle ---------------------------------------------------------------------------

    // Android 8.0 has no setShowWhenLocked/setTurnScreenOn yet: the window flags do the same.
    @Suppress("DEPRECATION")
    private fun showWhenLocked(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(on)
        else if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
    }

    @Suppress("DEPRECATION")
    private fun turnScreenOn(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) setTurnScreenOn(on)
        else if (on) window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        lockedAtStart = getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != false
        showWhenLocked(true)
        window.setWindowAnimations(0)
        if (alwaysOn) {
            // Always-on mode: the page wakes the screen once and keeps it on while music plays.
            turnScreenOn(true)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT < 31) wakeOldAndroid()
        }
        // "When I wake the screen" mode: the screen already is on and times out as usual.
        window.attributes = window.attributes.apply {
            screenBrightness = BRIGHTNESS_DIM
            if (Build.VERSION.SDK_INT >= 30) {
                display?.let { d ->
                    val cur = d.mode
                    d.supportedModes
                        .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                        .minByOrNull { it.refreshRate }
                        ?.let { preferredDisplayModeId = it.modeId }
                }
            }
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        buildUi()
        hideSystemBars()
        getSystemService(NotificationManager::class.java).cancel(LyricsEngine.FULLSCREEN_ID)
        registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_PRESENT))
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))

        content.alpha = 0f
        content.animate().alpha(1f).setDuration(300).start()
    }

    override fun onResume() {
        super.onResume()
        showing = true
        // Wake the screen only for the first appearance. If this stayed on, Android would turn
        // the screen back on every time the page resumes, so the power button couldn't switch it off.
        handler.postDelayed({ turnScreenOn(false) }, 1000)
        LyricsState.addListener(stateListener)
        // This page is a visible (foreground) screen, so it can refresh the location without the
        // background-location permission. Throttled to once every few hours inside captureIfDue.
        PreciseLocation.captureIfDue(this)
        navShown = !NavState.shown() // force renderNav() to set the panel up for this resume
        render(animate = false)
        handler.postDelayed(burnInShift, 60_000)
        handler.post(watchdog)
        startProximity()
        holdScreen(alwaysOn)
    }

    override fun onPause() {
        super.onPause()
        showing = false
        hiddenAt = SystemClock.elapsedRealtime()
        LyricsState.removeListener(stateListener)
        handler.removeCallbacksAndMessages(null)
        holdScreen(false)
        stopProximity()
        stopLocation()
        LyricsListenerService.engine?.refreshNow()
        // Screen went off while we were showing = power button pressed on purpose.
        // Not in the first moments: older Android pauses the page once while the screen is still waking.
        if (SystemClock.elapsedRealtime() - createdAt > 1500 &&
            !getSystemService(PowerManager::class.java).isInteractive) finish()
    }

    override fun finish() {
        val why = Throwable().stackTrace.drop(1).take(2).joinToString(" < ") { "${it.methodName}:${it.lineNumber}" }
        android.util.Log.i("AodLyrics", "Page closing ($why)")
        super.finish()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(unlockReceiver) }
        runCatching { unregisterReceiver(screenOffReceiver) }
        super.onDestroy()
    }

    // ---- Layout ------------------------------------------------------------------------------
    //
    //   2:54
    //   Saturday, 5 December
    //   (note)
    //
    //   previous line            <- faded
    //   CURRENT LINE             <- white, ~a third of the way down the lyrics area
    //   next line                <- dimmer with distance
    //   ...
    //
    //   Song title
    //   Artist

    private fun buildUi() {
        val side = dp(28)
        val regular = Fonts.weight(400)

        val clock = TextClock(this).apply {
            format12Hour = "h:mm"
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START // follow the page side, not the script
            format24Hour = "HH:mm"
            textSize = 44f
            typeface = regular
            setTextColor(white(0.88f))
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
        val date = TextClock(this).apply {
            format12Hour = "EEEE, d MMMM"
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START // follow the page side, not the script
            format24Hour = "EEEE, d MMMM"
            textSize = 15f
            typeface = regular
            setTextColor(white(0.45f))
            setPadding(0, dp(8), 0, 0)
        }
        val note = TextView(this).apply {
            text = Prefs.aodNote
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START // follow the page side, not the script
            textSize = 15f
            typeface = regular
            setTextColor(white(0.45f))
            setPadding(0, dp(2), 0, 0)
            visibility = if (Prefs.aodNote.isBlank()) View.GONE else View.VISIBLE
        }

        sheet = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // A scroll view only for its soft top/bottom fade; the user never scrolls it
        // (touches pass through to the close gestures).
        viewport = object : ScrollView(this) {
            override fun onTouchEvent(ev: MotionEvent?) = false
            override fun onInterceptTouchEvent(ev: MotionEvent?) = false
        }.apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(sheet, FrameLayout.LayoutParams(-1, -2))
        }
        // Soft top and bottom edges: two fixed black-to-clear strips over the lyrics. Much cheaper
        // than a scroll view fading edge, which repaints the whole area off-screen every frame.
        lyricsArea = FrameLayout(this).apply {
            addView(viewport, FrameLayout.LayoutParams(-1, -1))
            addView(fade(GradientDrawable.Orientation.TOP_BOTTOM), FrameLayout.LayoutParams(-1, dp(48), android.view.Gravity.TOP))
            addView(fade(GradientDrawable.Orientation.BOTTOM_TOP), FrameLayout.LayoutParams(-1, dp(72), android.view.Gravity.BOTTOM))
        }

        songTitle = TextView(this).apply {
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            textSize = 14f
            typeface = regular
            setTextColor(white(0.55f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        songArtist = TextView(this).apply {
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            textSize = 14f
            typeface = regular
            setTextColor(white(0.3f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        // Google Maps directions, when shown: the top half of the page.
        navPanel = buildNavPanel(regular)

        estimateNote = TextView(this).apply {
            text = "Approximate timing"
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START // follow the page side, not the script
            textSize = 12f
            typeface = regular
            setTextColor(white(0.25f))
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, dp(64), side, dp(40))
            header = LinearLayout(this@FakeAodActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(clock)
                addView(date)
                addView(note)
            }
            addView(header)
            addView(navPanel, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(lyricsArea, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(36); bottomMargin = dp(24) })
            addView(songTitle)
            addView(songArtist)
            addView(estimateNote)
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(content, FrameLayout.LayoutParams(-1, -1))
        }
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { close(stayAway = true); return true }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (vy < -1500 && abs(vy) > abs(vx)) { close(stayAway = true); return true }
                return false
            }
        })
        root.setOnTouchListener { _, ev -> gestures.onTouchEvent(ev) }
        setContentView(root)
    }

    /** Fade out. [stayAway]: don't come back until the person uses the phone again. */
    private fun close(stayAway: Boolean = false) {
        if (stayAway) LyricsEngine.suppressed = true
        content.animate().alpha(0f).setDuration(180).withEndAction { finish() }.start()
    }

    // ---- Rendering ---------------------------------------------------------------------------

    private fun render(animate: Boolean) {
        val np = LyricsState.nowPlaying
        if (np == null && !NavState.shown()) { finish(); return }
        renderNav()
        val hasMusic = np != null
        if (hasMusic != music) {
            music = hasMusic
            val v = if (hasMusic) View.VISIBLE else View.GONE
            lyricsArea.visibility = v
            songTitle.visibility = v
            songArtist.visibility = v
        }
        if (np == null) return
        if (np.songId != shownSongId) {
            shownSongId = np.songId
            songTitle.text = np.title
            songArtist.text = np.artist
        }

        val lyrics = LyricsState.lyrics
        // Rebuild for new lyrics, or for a new message while there are none ("No lyrics found").
        if (lyrics !== shownLyrics || (lyrics == null && LyricsState.status != shownStatus)) {
            shownLyrics = lyrics
            shownStatus = LyricsState.status
            estimateNote.visibility = if (lyrics?.estimated == true) View.VISIBLE else View.GONE
            buildSheet(lyrics)
            shownIndex = Int.MIN_VALUE
            viewport.post { place(LyricsState.index, animate = false) }
            return
        }
        if (LyricsState.index != shownIndex) place(LyricsState.index, animate)
    }

    private fun buildSheet(lyrics: Lyrics?) {
        sheet.removeAllViews()
        glide?.cancel()
        viewport.scrollTo(0, 0)
        val lines = lyrics?.synced.orEmpty()
        if (lines.isEmpty()) {
            content.layoutDirection = View.LAYOUT_DIRECTION_LTR
            rows = emptyList()
            rowOfLine = IntArray(0)
            val message = when {
                lyrics == null -> LyricsState.status
                else -> "No synced lyrics for this song"
            }
            sheet.addView(TextView(this).apply {
                text = message
                textSize = 17f
                setTextColor(white(0.4f))
            })
            return
        }
        val size = Prefs.aodTextSize.toFloat()
        val bold = Fonts.weight(700)
        // A Persian (right-to-left) song mirrors the whole page: clock, lyrics and song on the right.
        val rtl = TextMatch.mostlyRtl(lines.map { it.text })
        content.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        val list = ArrayList<TextView>()
        rowOfLine = IntArray(lines.size) { -1 }
        lines.forEachIndexed { i, line ->
            if (line.text.isBlank()) return@forEachIndexed
            rowOfLine[i] = list.size
            list += TextView(this).apply {
                text = line.text
                textSize = size
                typeface = bold
                setTextColor(Color.WHITE)
                setLineSpacing(0f, if (rtl) 1.25f else 1.1f) // Persian script needs more room
                setPadding(0, dp(9), 0, dp(9))
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                alpha = 0f
            }.also { sheet.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        }
        rows = list
        android.util.Log.i("AodLyrics", "Page: ${list.size} lyric rows (rtl=$rtl)")
    }

    /**
     * Glides the sheet so the active row sits a third of the way down the lyrics area,
     * and sets every row's brightness by its distance from it.
     */
    private fun place(index: Int, animate: Boolean) {
        shownIndex = index
        if (rows.isEmpty()) return
        if (viewport.height == 0 || rows[0].height == 0) {
            viewport.post { place(index, animate = false) } // not laid out yet
            return
        }

        // During an instrumental gap nothing is lit; we still anchor on the next sung line.
        val active = rowOfLine.getOrNull(index)?.takeIf { it >= 0 }
        val anchorRow = active ?: run {
            var next = index + 1
            while (next < rowOfLine.size && rowOfLine[next] < 0) next++
            rowOfLine.getOrNull(next)?.takeIf { it >= 0 } ?: rows.lastIndex
        }

        // Empty space above and below the lyrics, so the first and last lines can reach the anchor.
        val anchorY = viewport.height / 3
        if (sheet.paddingTop != anchorY) {
            sheet.setPadding(0, anchorY, 0, viewport.height)
            viewport.post { place(index, animate = false) }
            return
        }
        val target = rows[anchorRow].top - anchorY
        glide?.cancel()
        if (animate) {
            glide = ObjectAnimator.ofInt(viewport, "scrollY", viewport.scrollY, target).apply {
                duration = GLIDE_MS
                interpolator = GLIDE
                start()
            }
        } else {
            viewport.scrollTo(0, target)
        }

        rows.forEachIndexed { r, v ->
            val a = brightness(r - anchorRow, lit = active != null)
            if (abs(v.alpha - a) < 0.01f) return@forEachIndexed
            if (animate && abs(r - anchorRow) <= 5) {
                v.animate().alpha(a).setDuration(GLIDE_MS).setInterpolator(GLIDE).start()
            } else {
                v.alpha = a
            }
        }
    }

    private fun brightness(distance: Int, lit: Boolean): Float = when {
        distance == 0 -> if (lit) 1f else 0.4f
        distance == 1 -> 0.34f
        distance == 2 -> 0.22f
        distance > 2 -> 0.13f
        distance == -1 -> 0.2f
        else -> 0f
    }

    // ---- Directions --------------------------------------------------------------------------
    //
    //   [arrow]  Turn left onto Landran Rd        <- from Google Maps' notification
    //            toward Kharar
    //   ┌──────────────────────────────┐
    //   │   road outlines, heading up  │          <- RoadMapView
    //   │              ^               │
    //   └──────────────────────────────┘
    //   4:31          Arrive 4:35 PM  1.9 km
    //   ---------------------------------
    //   lyrics (bottom half)

    private fun buildNavPanel(regular: Typeface): LinearLayout {
        val bold = Fonts.weight(700)
        navArrow = ImageView(this).apply {
            colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        navTitle = TextView(this).apply {
            textSize = 22f
            typeface = bold
            setTextColor(white(0.95f))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        navDetail = TextView(this).apply {
            textSize = 15f
            typeface = regular
            setTextColor(white(0.5f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(navTitle)
            addView(navDetail)
        }
        val turnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(navArrow, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(16) })
            addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        }
        map = RoadMapView(this)
        navStatus = TextView(this).apply {
            textSize = 13f
            typeface = regular
            setTextColor(white(0.4f))
            gravity = android.view.Gravity.CENTER
        }
        val mapBox = FrameLayout(this).apply {
            addView(map, FrameLayout.LayoutParams(-1, -1))
            addView(navStatus, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.CENTER))
        }
        val clock = TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = 15f
            typeface = regular
            setTextColor(white(0.7f))
            fontFeatureSettings = "tnum"
        }
        navEta = TextView(this).apply {
            textSize = 15f
            typeface = regular
            setTextColor(white(0.5f))
            gravity = android.view.Gravity.END
        }
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(clock, LinearLayout.LayoutParams(0, -2, 1f))
            addView(navEta)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR // directions read left to right even for a Persian song
            visibility = View.GONE
            addView(turnRow)
            addView(mapBox, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12); bottomMargin = dp(8) })
            addView(footer)
        }
    }

    /** Shows or hides the directions half and fills it from [NavState]. */
    private fun renderNav() {
        val shown = NavState.shown()
        if (shown != navShown) {
            navShown = shown
            navPanel.visibility = if (shown) View.VISIBLE else View.GONE
            header.visibility = if (shown) View.GONE else View.VISIBLE
            (lyricsArea.layoutParams as LinearLayout.LayoutParams).topMargin = if (shown) dp(16) else dp(36)
            // Map half a little taller than the lyrics half: it holds the turn text and footer too.
            (navPanel.layoutParams as LinearLayout.LayoutParams).weight = 1.25f
            content.setPadding(content.paddingLeft, if (shown) dp(36) else dp(64), content.paddingRight, content.paddingBottom)
            lyricsArea.requestLayout()
            if (shown) startLocation() else stopLocation()
            if (rows.isNotEmpty()) viewport.post { place(LyricsState.index, animate = false) }
        }
        if (!shown) return
        if (navTitle.text.toString() != NavState.title) navTitle.text = NavState.title
        val detail = NavState.text
        if (navDetail.text.toString() != detail) navDetail.text = detail
        navDetail.visibility = if (detail.isBlank()) View.GONE else View.VISIBLE
        NavState.arrow.let { if (navArrow.tag !== it) { navArrow.setImageBitmap(it); navArrow.tag = it } }
        navArrow.visibility = if (NavState.arrow == null) View.GONE else View.VISIBLE
        val left = NavState.remainingM.takeIf { it >= 0 }?.let { formatDistance(it) }.orEmpty()
        val eta = listOf(NavState.eta, left).filter { it.isNotBlank() }.joinToString("   ")
        if (navEta.text.toString() != eta) navEta.text = eta
        map.setTurn(NavState.turnDistanceM(), NavState.turnAngle(), NavState.street())
        updateMapStatus()
    }

    private fun formatDistance(m: Int) =
        if (m >= 1000) String.format(java.util.Locale.US, "%.1f km", m / 1000f) else "$m m"

    private fun updateMapStatus() {
        val text = when {
            !hasLocationPermission() -> "Allow location for AOD Lyrics to see the map"
            !map.hasLocation() -> "Waiting for location"
            RoadData.roads.isEmpty() -> "Loading roads"
            else -> ""
        }
        if (navStatus.text.toString() != text) navStatus.text = text
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private var locationManager: LocationManager? = null
    private var lastFix: Location? = null
    private val roadsLoaded: () -> Unit = { updateMapStatus() }

    /**
     * Location from the "passive" provider: the fixes Google Maps is already getting for its own
     * navigation. This page never turns on GPS itself, so the map costs no extra GPS power.
     */
    @Suppress("MissingPermission")
    private fun startLocation() {
        if (!hasLocationPermission() || locationManager != null) return
        RoadData.init(this)
        val lm = getSystemService(LocationManager::class.java) ?: return
        locationManager = lm
        RoadData.addListener(roadsLoaded)
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos }
            ?.let { onFix(it) }
        runCatching {
            lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 1000L, 2f, locationListener, Looper.getMainLooper())
        }
        SimDrive.listener = { onFix(it) }
    }

    private fun stopLocation() {
        SimDrive.listener = null
        locationManager?.removeUpdates(locationListener)
        locationManager = null
        RoadData.removeListener(roadsLoaded)
    }

    // Real fixes are ignored during a test drive. All four methods are spelled out: before
    // Android 11 the other three have no default and a lambda would crash when they're called.
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) { if (!SimDrive.active) onFix(location) }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private fun onFix(loc: Location) {
        val prev = lastFix
        // Heading: from the fix when moving; otherwise from the last two fixes; else keep the old one.
        val bearing = when {
            loc.hasBearing() && loc.hasSpeed() && loc.speed > 1.5f -> loc.bearing
            prev != null && prev.distanceTo(loc) > 8f -> prev.bearingTo(loc).let { (it + 360f) % 360f }
            else -> null
        }
        if (prev == null || bearing != null || prev.distanceTo(loc) > 8f) lastFix = loc
        map.setLocation(loc.latitude, loc.longitude, bearing, if (loc.hasSpeed()) loc.speed else 0f)
        updateMapStatus()
    }

    // ---- Background jobs ---------------------------------------------------------------------

    /** Move everything by a few pixels once a minute so nothing burns into the OLED. */
    private val burnInShift = object : Runnable {
        override fun run() {
            content.translationX = Random.nextInt(-dp(6), dp(7)).toFloat()
            content.translationY = Random.nextInt(-dp(10), dp(11)).toFloat()
            handler.postDelayed(this, 60_000)
        }
    }

    /**
     * Close when the music stops or has been paused for 20 seconds, when the sleep timer runs
     * out, or when the phone has been lying still for 3 minutes (always-on mode).
     */
    private val watchdog = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            when {
                NavState.shown() -> pausedSince = 0L // directions keep the page up
                LyricsState.nowPlaying == null -> { close(); return }
                LyricsListenerService.engine?.sleepTimerExpired() == true -> { close(stayAway = true); return }
                alwaysOn && Prefs.closeWhenStill && now - lastMovedAt > STILL_MS -> { close(stayAway = true); return }
                LyricsState.isPlaying -> pausedSince = 0L
                pausedSince == 0L -> pausedSince = now
                now - pausedSince > 20_000 -> { close(); return }
            }
            if (alwaysOn) holdScreen(true) // renews the lock's safety timeout
            handler.postDelayed(this, 2_000)
        }
    }

    /**
     * Keeps the screen on while the page is up in always-on mode. The window's keep-screen-on flag
     * alone isn't enough on some phones (ColorOS): the lock screen's own ~10-second timeout still
     * switched the screen off, and the page then took that for a power-button press and stayed
     * away. A screen wake lock isn't subject to that timeout. The power button still turns the
     * screen off as normal. A 5-minute safety timeout, renewed every 2 s by the watchdog, means a
     * lock can never be left behind.
     */
    private var screenLock: PowerManager.WakeLock? = null

    @Suppress("DEPRECATION")
    private fun holdScreen(on: Boolean) {
        if (!on) {
            screenLock?.let { if (it.isHeld) it.release() }
            screenLock = null
            return
        }
        val lock = screenLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "AodLyrics:lyricsPage")
            .apply { setReferenceCounted(false) }
            .also { screenLock = it }
        lock.acquire(5 * 60_000L)
    }

    /** Older Android pauses a page opened while the phone sleeps before it can turn the screen on. */
    @Suppress("DEPRECATION")
    private fun wakeOldAndroid() {
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isInteractive) {
            pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "AodLyrics:wake").acquire(3000)
        }
    }

    /** Power button (or screen timeout): leave at once so the screen stays off. */
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // A late message from before this page woke the screen: the screen is on, so stay.
            if (getSystemService(PowerManager::class.java).isInteractive) return
            hiddenAt = SystemClock.elapsedRealtime()
            showing = false
            finish()
        }
    }

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // Phones with no lock screen say "unlocked" as soon as this page wakes the screen.
            if (alwaysOn && !lockedAtStart && SystemClock.elapsedRealtime() - createdAt < 3000) return
            finish()
        }
    }
    private val createdAt = SystemClock.elapsedRealtime()
    private var lockedAtStart = true

    // Pocket detection: if the proximity sensor stays covered, close so the screen can sleep.
    private var sensorManager: SensorManager? = null
    private val proximityListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val near = e.values[0] < e.sensor.maximumRange.coerceAtMost(5f)
            handler.removeCallbacks(pocketClose)
            if (near) handler.postDelayed(pocketClose, 1200)
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    private val pocketClose = Runnable { LyricsEngine.suppressed = true; finish() }

    private var lastMovedAt = SystemClock.elapsedRealtime()
    private val lastAccel = FloatArray(3)
    private val motionListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val dx = e.values[0] - lastAccel[0]
            val dy = e.values[1] - lastAccel[1]
            val dz = e.values[2] - lastAccel[2]
            if (dx * dx + dy * dy + dz * dz > 0.25f) lastMovedAt = SystemClock.elapsedRealtime()
            e.values.copyInto(lastAccel, 0, 0, 3)
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private var screenLevel = BRIGHTNESS_DIM
    private val lightListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val lux = e.values[0]
            // Small overlaps between bands so the level doesn't flicker at a boundary.
            val target = when {
                lux < 5f -> BRIGHTNESS_DARK
                lux < 60f -> if (screenLevel == BRIGHTNESS_DARK && lux < 8f) BRIGHTNESS_DARK else BRIGHTNESS_DIM
                lux < 1000f -> if (screenLevel == BRIGHTNESS_DIM && lux < 80f) BRIGHTNESS_DIM else BRIGHTNESS_INDOOR
                else -> if (screenLevel == BRIGHTNESS_INDOOR && lux < 1300f) BRIGHTNESS_INDOOR else BRIGHTNESS_DAYLIGHT
            }
            if (target != screenLevel) {
                screenLevel = target
                window.attributes = window.attributes.apply { screenBrightness = target }
            }
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private fun startProximity() {
        val sm = getSystemService(SensorManager::class.java) ?: return
        sensorManager = sm
        sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
            sm.registerListener(proximityListener, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
            sm.registerListener(lightListener, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        if (alwaysOn && Prefs.closeWhenStill) {
            lastMovedAt = SystemClock.elapsedRealtime()
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                // 5 samples a second, delivered in batches of up to 2 s.
                sm.registerListener(motionListener, it, 200_000, 2_000_000)
            }
        }
    }

    private fun stopProximity() {
        sensorManager?.unregisterListener(proximityListener)
        sensorManager?.unregisterListener(lightListener)
        sensorManager?.unregisterListener(motionListener)
        handler.removeCallbacks(pocketClose)
    }

    // ---- Helpers -----------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun fade(orientation: GradientDrawable.Orientation) = View(this).apply {
        background = GradientDrawable(orientation, intArrayOf(Color.BLACK, Color.TRANSPARENT))
    }

    private fun white(alpha: Float) = Color.argb((alpha * 255).toInt(), 255, 255, 255)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
