package dev.aodlyrics

import android.app.Activity
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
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

        private const val GLIDE_MS = 520L
        private val GLIDE = PathInterpolator(0.2f, 0f, 0f, 1f)
    }

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var content: LinearLayout
    private lateinit var viewport: ScrollView
    private var glide: ObjectAnimator? = null
    private lateinit var sheet: LinearLayout
    private lateinit var songTitle: TextView
    private lateinit var songArtist: TextView
    private lateinit var estimateNote: TextView

    private var rows: List<TextView> = emptyList()
    /** For each lyric line: the row that shows it, or -1 for blank (instrumental) lines. */
    private var rowOfLine = IntArray(0)
    private var shownLyrics: Lyrics? = null
    private var shownSongId: String? = null
    private var shownIndex = Int.MIN_VALUE
    private var pausedSince = 0L

    private val stateListener: () -> Unit = { render(animate = true) }

    // ---- Lifecycle ---------------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.setWindowAnimations(0)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = 0.05f
            if (Build.VERSION.SDK_INT >= 30) {
                display?.let { d ->
                    val cur = d.mode
                    d.supportedModes
                        .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                        .minByOrNull { it.refreshRate }
                        ?.let { preferredDisplayModeId = it.modeId }
                }
            }
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        buildUi()
        hideSystemBars()
        getSystemService(NotificationManager::class.java).cancel(LyricsEngine.FULLSCREEN_ID)
        registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_PRESENT))

        content.alpha = 0f
        content.animate().alpha(1f).setDuration(300).start()
    }

    override fun onResume() {
        super.onResume()
        showing = true
        LyricsState.addListener(stateListener)
        render(animate = false)
        handler.postDelayed(burnInShift, 60_000)
        handler.post(watchdog)
        startProximity()
    }

    override fun onPause() {
        super.onPause()
        showing = false
        hiddenAt = SystemClock.elapsedRealtime()
        LyricsState.removeListener(stateListener)
        handler.removeCallbacksAndMessages(null)
        stopProximity()
        LyricsListenerService.engine?.refreshNow()
        // Screen went off while we were showing = power button pressed on purpose.
        if (!getSystemService(PowerManager::class.java).isInteractive) finish()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(unlockReceiver) }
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
        val regular = Typeface.create(Typeface.DEFAULT, 400, false)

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
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(56))
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(sheet, FrameLayout.LayoutParams(-1, -2))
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
            addView(clock)
            addView(date)
            addView(note)
            addView(viewport, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(36); bottomMargin = dp(24) })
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
            override fun onDoubleTap(e: MotionEvent): Boolean { close(); return true }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (vy < -1500 && abs(vy) > abs(vx)) { close(); return true }
                return false
            }
        })
        root.setOnTouchListener { _, ev -> gestures.onTouchEvent(ev) }
        setContentView(root)
    }

    private fun close() {
        content.animate().alpha(0f).setDuration(180).withEndAction { finish() }.start()
    }

    // ---- Rendering ---------------------------------------------------------------------------

    private fun render(animate: Boolean) {
        val np = LyricsState.nowPlaying ?: run { finish(); return }
        if (np.songId != shownSongId) {
            shownSongId = np.songId
            songTitle.text = np.title
            songArtist.text = np.artist
        }
        val lyrics = LyricsState.lyrics
        if (lyrics !== shownLyrics) {
            shownLyrics = lyrics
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
        val bold = Typeface.create(Typeface.DEFAULT, 700, false)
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

    // ---- Background jobs ---------------------------------------------------------------------

    /** Move everything by a few pixels once a minute so nothing burns into the OLED. */
    private val burnInShift = object : Runnable {
        override fun run() {
            content.translationX = Random.nextInt(-dp(6), dp(7)).toFloat()
            content.translationY = Random.nextInt(-dp(10), dp(11)).toFloat()
            handler.postDelayed(this, 60_000)
        }
    }

    /** Close when the music stops, or has been paused for 20 seconds. */
    private val watchdog = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            when {
                LyricsState.nowPlaying == null -> { close(); return }
                LyricsState.isPlaying -> pausedSince = 0L
                pausedSince == 0L -> pausedSince = now
                now - pausedSince > 20_000 -> { close(); return }
            }
            handler.postDelayed(this, 2_000)
        }
    }

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = finish()
    }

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
    private val pocketClose = Runnable { finish() }

    private fun startProximity() {
        val sm = getSystemService(SensorManager::class.java) ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return
        sensorManager = sm
        sm.registerListener(proximityListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    private fun stopProximity() {
        sensorManager?.unregisterListener(proximityListener)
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

    private fun white(alpha: Float) = Color.argb((alpha * 255).toInt(), 255, 255, 255)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
