package dev.aodlyrics

import android.animation.ValueAnimator
import android.app.Activity
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlin.math.abs
import kotlin.random.Random

/**
 * The lyrics "always-on display": a mostly-black page over the lock screen that shows the
 * time, date, battery, your note, the album cover and the current lyric, which fills with
 * colour as it is sung.
 *
 * Gestures: double-tap or swipe up to close. Covering the screen (pocket) closes it too.
 * It closes by itself when you unlock the phone or when the music has been paused a while.
 */
class FakeAodActivity : Activity() {

    companion object {
        @Volatile private var showing = false
        @Volatile private var hiddenAt = 0L

        /** True while the page is up, or if it was just closed (e.g. by the power button). */
        fun wasJustShowing() = showing || SystemClock.elapsedRealtime() - hiddenAt < 1500

        fun isShowing() = showing
    }

    private val handler = Handler(Looper.getMainLooper())
    private val anim get() = Prefs.aodAnimations

    private lateinit var glow: GlowBackgroundView
    private lateinit var content: LinearLayout
    private lateinit var battery: TextView
    private lateinit var art: ImageView
    private lateinit var artRing: FrameLayout
    private lateinit var songTitle: TextView
    private lateinit var songArtist: TextView
    private lateinit var prevView: TextView
    private lateinit var lineView: KaraokeTextView
    private lateinit var nextView: TextView
    private lateinit var hint: TextView

    private var shownSongId: String? = null
    private var shownIndex = Int.MIN_VALUE
    private var shownLyrics: Lyrics? = null
    private var wasPlaying = false
    private var accent = DEFAULT_ACCENT
    private var pausedSince = 0L

    private var colorAnim: ValueAnimator? = null
    private var spin: android.animation.ObjectAnimator? = null

    private val stateListener: () -> Unit = { render(animated = true) }

    // ---- Lifecycle ---------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.setWindowAnimations(0)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = 0.05f
            preferredRefreshRate = 60f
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
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        // Fade in, so taking over from the phone's own AOD feels like one smooth display.
        content.alpha = 0f
        content.translationY = dp(14).toFloat()
        content.animate().alpha(1f).translationY(0f).setDuration(if (anim) 650 else 1)
            .setInterpolator(DecelerateInterpolator(2f)).start()
    }

    override fun onResume() {
        super.onResume()
        showing = true
        LyricsState.addListener(stateListener)
        render(animated = false)
        glow.setRunning(true)
        handler.postDelayed(burnInShift, 60_000)
        handler.post(watchdog)
        handler.postDelayed({ hint.animate().alpha(0f).setDuration(800).start() }, 3500)
        startProximity()
    }

    override fun onPause() {
        super.onPause()
        showing = false
        hiddenAt = SystemClock.elapsedRealtime()
        LyricsState.removeListener(stateListener)
        handler.removeCallbacksAndMessages(null)
        glow.setRunning(false)
        stopProximity()
        LyricsListenerService.engine?.refreshNow()
        // Screen went off while we were showing = power button pressed on purpose.
        if (!getSystemService(PowerManager::class.java).isInteractive) finish()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(unlockReceiver) }
        runCatching { unregisterReceiver(batteryReceiver) }
        spin?.cancel()
        colorAnim?.cancel()
        super.onDestroy()
    }

    // ---- UI ----------------------------------------------------------------------------------

    private fun buildUi() {
        val thin = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
        val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

        glow = GlowBackgroundView(this).apply { animate = anim }

        val clock = TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = 76f
            typeface = thin
            setTextColor(Color.rgb(232, 232, 240))
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        val date = TextClock(this).apply {
            format12Hour = "EEE, d MMMM"
            format24Hour = "EEE, d MMMM"
            textSize = 15f
            typeface = light
            setTextColor(Color.rgb(150, 150, 162))
        }
        battery = TextView(this).apply {
            textSize = 15f
            typeface = light
            setTextColor(Color.rgb(150, 150, 162))
        }
        val dateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
            addView(date)
            addView(battery)
        }
        val note = TextView(this).apply {
            text = Prefs.aodNote
            textSize = 14f
            typeface = light
            setTextColor(Color.rgb(120, 120, 132))
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(6), dp(24), 0)
            visibility = if (Prefs.aodNote.isBlank()) View.GONE else View.VISIBLE
        }

        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = ViewOutlineProvider.BACKGROUND
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(24, 24, 30)) }
            clipToOutline = true
        }
        artRing = FrameLayout(this).apply {
            setPadding(dp(3), dp(3), dp(3), dp(3))
            addView(art, FrameLayout.LayoutParams(dp(96), dp(96)))
        }
        songTitle = TextView(this).apply {
            textSize = 15f
            typeface = medium
            setTextColor(Color.rgb(225, 225, 232))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(32), dp(14), dp(32), 0)
        }
        songArtist = TextView(this).apply {
            textSize = 13f
            typeface = light
            setTextColor(Color.rgb(130, 130, 142))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(32), dp(2), dp(32), 0)
        }

        val size = Prefs.aodTextSize.toFloat()
        prevView = smallLine(size)
        nextView = smallLine(size)
        lineView = KaraokeTextView(this).apply {
            textSize = size
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(98, 98, 110))
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.08f)
            setPadding(dp(28), dp(10), dp(28), dp(10))
            glowRadius = dp(6).toFloat()
        }

        hint = TextView(this).apply {
            text = "Double-tap or swipe up to close"
            textSize = 11f
            setTextColor(Color.rgb(80, 80, 92))
            gravity = Gravity.CENTER
        }

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(View(context), LinearLayout.LayoutParams(1, 0, 0.55f))
            addView(clock)
            addView(dateRow)
            addView(note)
            addView(View(context), LinearLayout.LayoutParams(1, 0, 0.45f))
            addView(artRing, LinearLayout.LayoutParams(-2, -2))
            addView(songTitle, LinearLayout.LayoutParams(-1, -2))
            addView(songArtist, LinearLayout.LayoutParams(-1, -2))
            addView(View(context), LinearLayout.LayoutParams(1, dp(26)))
            addView(prevView, LinearLayout.LayoutParams(-1, -2))
            addView(lineView, LinearLayout.LayoutParams(-1, -2))
            addView(nextView, LinearLayout.LayoutParams(-1, -2))
            addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
            addView(hint, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(28) })
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(glow, FrameLayout.LayoutParams(-1, -1))
            addView(content, FrameLayout.LayoutParams(-1, -1))
        }
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { close(); return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                hint.animate().alpha(1f).setDuration(200).withEndAction {
                    hint.animate().alpha(0f).setStartDelay(1800).setDuration(600).start()
                }.start()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (vy < -1500 && abs(vy) > abs(vx)) { close(); return true }
                return false
            }
        })
        root.setOnTouchListener { _, ev -> gestures.onTouchEvent(ev) }
        setContentView(root)
    }

    private fun smallLine(size: Float) = TextView(this).apply {
        textSize = size * 0.58f
        setTextColor(Color.rgb(92, 92, 104))
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(36), dp(4), dp(36), dp(4))
    }

    private fun close() {
        content.animate().alpha(0f).translationY(-dp(20).toFloat()).setDuration(220).withEndAction { finish() }.start()
    }

    // ---- Rendering ---------------------------------------------------------------------------

    private fun render(animated: Boolean) {
        val np = LyricsState.nowPlaying
        if (np == null) { finish(); return }

        if (np.songId != shownSongId) {
            shownSongId = np.songId
            songTitle.text = np.title
            songArtist.text = np.artist
            shownIndex = Int.MIN_VALUE
        }
        updateArtAndColour(animated)

        val lyrics = LyricsState.lyrics
        val playing = LyricsState.isPlaying
        if (lyrics !== shownLyrics || LyricsState.index != shownIndex) {
            shownLyrics = lyrics
            shownIndex = LyricsState.index
            showLines(animated)
            restartKaraoke()
        } else if (playing != wasPlaying) {
            restartKaraoke()
        }
        if (playing != wasPlaying) {
            wasPlaying = playing
            if (playing) spin?.resume() else spin?.pause()
        }
    }

    private fun showLines(animated: Boolean) {
        val lyrics = LyricsState.lyrics
        val lines = lyrics?.synced.orEmpty()
        val i = LyricsState.index

        val (prev, cur, next) = when {
            lyrics == null -> Triple("", "♪", LyricsState.status)
            lines.isEmpty() -> Triple("", "♪", "Synced lyrics aren't available for this song")
            i < 0 -> Triple("", "♪", lines.firstOrNull()?.text.orEmpty())
            else -> Triple(
                lines.getOrNull(i - 1)?.text.orEmpty(),
                lines[i].text.ifBlank { "♪" },
                if (Prefs.showNextLine) lines.getOrNull(i + 1)?.text.orEmpty() else ""
            )
        }
        prevView.text = prev
        lineView.text = cur
        updateNotePulse(cur == "♪")
        nextView.text = next
        prevView.visibility = if (prev.isBlank()) View.INVISIBLE else View.VISIBLE
        nextView.visibility = if (next.isBlank()) View.INVISIBLE else View.VISIBLE

        if (!animated) return
        if (!anim) {
            // Battery saver: one short fade (about a dozen frames per line).
            lineView.alpha = 0.2f
            lineView.animate().alpha(1f).setDuration(200).start()
            return
        }
        // The three lines glide up like a scrolling lyrics sheet; the new line focuses in.
        val rise = dp(30).toFloat()
        for (v in listOf(prevView, nextView)) {
            v.translationY = rise
            v.alpha = 0f
            v.animate().translationY(0f).alpha(1f).setDuration(520).setInterpolator(DecelerateInterpolator(2f)).start()
        }
        lineView.translationY = rise
        lineView.alpha = 0f
        lineView.scaleX = 0.93f
        lineView.scaleY = 0.93f
        lineView.animate().translationY(0f).alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(560).setInterpolator(DecelerateInterpolator(2.2f)).start()
        if (Build.VERSION.SDK_INT >= 31) {
            ValueAnimator.ofFloat(22f, 0.01f).apply {
                duration = 480
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val r = it.animatedValue as Float
                    lineView.setRenderEffect(if (r < 0.5f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL))
                }
                start()
            }
        }
    }

    private var pulse: android.animation.ObjectAnimator? = null

    /** During intros and instrumental breaks the note slowly breathes instead of sitting still. */
    private fun updateNotePulse(on: Boolean) {
        if (on && anim) {
            if (pulse == null) {
                pulse = android.animation.ObjectAnimator.ofFloat(lineView, View.ALPHA, 1f, 0.35f).apply {
                    duration = 1400
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    startDelay = 600
                    start()
                }
            }
        } else if (pulse != null) {
            pulse?.cancel()
            pulse = null
            lineView.alpha = 1f
        }
    }

    /**
     * Fills the current line with colour over the time it is sung.
     * Battery saver: 5 updates a second (the soft edge hides the steps). Full effects: 30.
     */
    private val karaokeTick = object : Runnable {
        override fun run() {
            val p = karaokeProgress()
            lineView.progress = p ?: 0f
            if (p != null && p < 1f && LyricsState.isPlaying) handler.postDelayed(this, if (anim) 33L else 200L)
        }
    }

    private fun restartKaraoke() {
        handler.removeCallbacks(karaokeTick)
        handler.post(karaokeTick)
    }

    private fun karaokeProgress(): Float? {
        val lines = LyricsState.lyrics?.synced.orEmpty()
        val i = LyricsState.index
        val np = LyricsState.nowPlaying ?: return null
        val line = lines.getOrNull(i) ?: return null
        if (line.text.isBlank()) return null
        val start = line.timeMs
        val nextStart = lines.getOrNull(i + 1)?.timeMs ?: (start + 5000)
        // Singers usually finish a line a little before the next one starts.
        val end = start + ((nextStart - start) * 0.88f).toLong().coerceAtLeast(400)
        val pos = (LyricsListenerService.engine?.positionMs() ?: start) + Prefs.offsetFor(np.songId)
        return ((pos - start).toFloat() / (end - start)).coerceIn(0f, 1f)
    }

    private fun updateArtAndColour(animated: Boolean) {
        val bmp = LyricsState.art
        if (art.tag !== bmp) {
            art.tag = bmp
            if (bmp != null) {
                art.setImageBitmap(bmp)
                artRing.visibility = View.VISIBLE
                if (animated && anim) {
                    art.alpha = 0f
                    art.animate().alpha(1f).setDuration(500).start()
                }
            } else {
                artRing.visibility = View.GONE
            }
            if (anim && spin == null && bmp != null) {
                spin = android.animation.ObjectAnimator.ofFloat(art, View.ROTATION, 0f, 360f).apply {
                    duration = 26_000
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    start()
                    if (!LyricsState.isPlaying) pause()
                }
            }
        }

        val target = LyricsState.accent
        if (target != accent || artRing.background == null) {
            colorAnim?.cancel()
            val from = accent
            accent = target
            val apply = { c: Int ->
                glow.color = c
                lineView.glowColor = c
                lineView.fillColor = blend(c, Color.WHITE, 0.72f)
                artRing.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(2), withAlpha(c, 150))
                }
            }
            if (animated && anim) {
                colorAnim = ValueAnimator.ofArgb(from, target).apply {
                    duration = 900
                    addUpdateListener { apply(it.animatedValue as Int) }
                    start()
                }
            } else apply(target)
        }
    }

    // ---- Background jobs ---------------------------------------------------------------------

    /** Nudge everything a little every minute so nothing burns into the OLED. */
    private val burnInShift = object : Runnable {
        override fun run() {
            val x = Random.nextInt(-dp(10), dp(11)).toFloat()
            val y = Random.nextInt(-dp(16), dp(17)).toFloat()
            if (anim) content.animate().translationX(x).translationY(y).setDuration(2000).start()
            else { content.translationX = x; content.translationY = y }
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
        override fun onReceive(c: Context, i: Intent) = finish() // unlocked: get out of the way
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (level < 0) return
            val pct = level * 100 / scale.coerceAtLeast(1)
            battery.text = "   ·   " + (if (plugged) "⚡ " else "") + "$pct%"
        }
    }

    // Pocket detection: if the proximity sensor stays covered, close so the screen can sleep.
    private var sensorManager: SensorManager? = null
    private val proximityListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val near = e.values[0] < (e.sensor.maximumRange.coerceAtMost(5f))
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

    private fun blend(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
        return Color.rgb(r, g, bl)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
