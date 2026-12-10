package dev.aodlyrics

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Sync lyrics by hand: paste the lyrics, play the song from the start and tap each time a new
 * line begins. The result is saved on the phone and can be shared on LRCLIB.
 */
class SyncActivity : Activity() {

    private companion object {
        val BG = Color.parseColor("#0E0E12")
        val SURFACE = Color.parseColor("#2A2A36")
        val TEXT = Color.parseColor("#EDEDF2")
        val DIM = Color.parseColor("#8A8A99")
        val FAINT = Color.parseColor("#55555F")
        val ACCENT = Color.parseColor("#8AB4FF")
        const val REACTION_MS = 150L // people tap a little after they hear the line start
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var song: NowPlaying
    private var lines: List<String> = emptyList()
    private val times = mutableListOf<Long>()

    // Tapping screen views
    private var clockView: TextView? = null
    private var prevView: TextView? = null
    private var curView: TextView? = null
    private var nextView: TextView? = null
    private var countView: TextView? = null

    private val tick = object : Runnable {
        override fun run() {
            val e = LyricsListenerService.engine
            clockView?.text = if (e != null) "${fmt(e.positionMs())} / ${fmt(song.durationMs)}" else ""
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val np = LyricsState.nowPlaying
        if (np == null || LyricsListenerService.engine == null) {
            toast("Play the song in YouTube Music or Spotify first")
            finish()
            return
        }
        song = np
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(dp(20) + b.left, dp(16) + b.top, dp(20) + b.right, dp(16) + b.bottom)
            }
            insets
        }
        setContentView(root)
        showEditor()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---- 1. Paste the lyrics -----------------------------------------------------------------

    private fun showEditor() {
        handler.removeCallbacks(tick)
        root.removeAllViews()
        header("Sync lyrics")
        root.addView(text("${song.title}\n${song.artist}", 14f, DIM).apply { setPadding(0, 0, 0, dp(12)) })
        root.addView(text(
            "Paste the lyrics below, one line per line. Then the song restarts and you tap each time a new line begins.",
            14f, TEXT
        ))

        val current = LyricsState.lyrics
        val start = when {
            current == null -> ""
            current.isSynced && !current.estimated -> current.synced.filter { it.text.isNotBlank() }.joinToString("\n") { it.text }
            else -> current.plain.orEmpty().takeIf { it != "Instrumental" }.orEmpty()
        }
        val editor = EditText(this).apply {
            setText(if (lines.isNotEmpty()) lines.joinToString("\n") else start)
            hint = "Paste lyrics here"
            setTextColor(TEXT)
            setHintTextColor(FAINT)
            textSize = 16f
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setSingleLine(false)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_TEXT_START
            background = rounded(SURFACE, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        root.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12); bottomMargin = dp(12) })
        root.addView(button("Start syncing", primary = true) {
            val parsed = editor.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (parsed.size < 2) { toast("Paste at least two lines"); return@button }
            lines = parsed
            times.clear()
            showTapping()
            restartSong()
        })
    }

    // ---- 2. Tap along ------------------------------------------------------------------------

    private fun showTapping() {
        root.removeAllViews()
        header("Tap when each line starts")
        clockView = text("", 14f, DIM)
        root.addView(clockView)

        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        prevView = lyricLine(18f, FAINT)
        curView = lyricLine(26f, TEXT).apply { typeface = Typeface.DEFAULT_BOLD }
        nextView = lyricLine(18f, DIM)
        block.addView(prevView); block.addView(curView); block.addView(nextView)
        root.addView(block, LinearLayout.LayoutParams(-1, 0, 1f))

        countView = text("", 13f, DIM).apply { gravity = Gravity.CENTER }
        root.addView(countView)

        // The whole lower area is one big tap target.
        val tapZone = TextView(this).apply {
            text = "Tap"
            textSize = 20f
            setTextColor(BG)
            gravity = Gravity.CENTER
            background = rounded(ACCENT, 24)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                tap()
            }
        }
        root.addView(tapZone, LinearLayout.LayoutParams(-1, dp(220)).apply { topMargin = dp(12) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button("Undo") { undo() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        row.addView(button("Start over") { times.clear(); restartSong(); refreshTapping() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        row.addView(button("Edit lyrics") { pause(); showEditor() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        refreshTapping()
        handler.post(tick)
    }

    private fun tap() {
        if (times.size >= lines.size) return
        val pos = LyricsListenerService.engine?.positionMs() ?: return
        times += (pos - REACTION_MS).coerceAtLeast(times.lastOrNull() ?: 0L).coerceAtLeast(0L)
        if (times.size == lines.size) showDone() else refreshTapping()
    }

    private fun undo() {
        if (times.isEmpty()) return
        times.removeAt(times.lastIndex)
        // Jump back a little before the line you are redoing.
        val back = ((times.lastOrNull() ?: 0L) - 2000).coerceAtLeast(0L)
        LyricsListenerService.engine?.controller?.transportControls?.seekTo(back)
        refreshTapping()
    }

    private fun refreshTapping() {
        val i = times.size
        prevView?.text = lines.getOrNull(i - 1).orEmpty()
        curView?.text = lines.getOrNull(i).orEmpty()
        nextView?.text = lines.getOrNull(i + 1).orEmpty()
        countView?.text = "Line ${i + 1} of ${lines.size}"
    }

    // ---- 3. Save -----------------------------------------------------------------------------

    private fun showDone() {
        handler.removeCallbacks(tick)
        root.removeAllViews()
        header("All ${lines.size} lines timed")
        root.addView(text("Save them to use them on the lock screen from now on.", 14f, TEXT))
        val share = CheckBox(this).apply {
            text = "Also share them on LRCLIB, so other people get synced lyrics for this song"
            setTextColor(TEXT)
            textSize = 14f
            buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            setPadding(dp(4), dp(16), 0, dp(16))
        }
        root.addView(share)
        root.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        root.addView(button("Save", primary = true) { save(share.isChecked) })
        root.addView(button("Redo the timing") { times.clear(); showTapping(); restartSong() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun save(share: Boolean) {
        val synced = lines.zip(times) { text, t -> LyricLine(t, text) }
        val plain = lines.joinToString("\n")
        val lyrics = Lyrics(synced, plain, "You")
        LyricsRepository.saveManual(this, song, lyrics)
        LyricsListenerService.engine?.reloadCurrent()

        if (share) {
            val (title, artist) = TitleCleaner.clean(song.title, song.artist)
            val app = applicationContext
            Thread {
                val ok = runCatching {
                    LrclibClient.publish(title, artist, song.album, ((song.durationMs + 500) / 1000).toInt(), plain, LrclibClient.toLrc(synced))
                }.getOrDefault(false)
                handler.post {
                    Toast.makeText(app, if (ok) "Shared on LRCLIB. Thank you!" else "Couldn't share on LRCLIB. Your lyrics are still saved.", Toast.LENGTH_LONG).show()
                }
            }.start()
            toast("Saved. Sharing on LRCLIB in the background…")
        } else {
            toast("Saved")
        }
        finish()
    }

    // ---- Helpers -----------------------------------------------------------------------------

    private fun restartSong() {
        val c = LyricsListenerService.engine?.controller?.transportControls ?: return
        c.seekTo(0)
        c.play()
    }

    private fun pause() {
        LyricsListenerService.engine?.controller?.transportControls?.pause()
    }

    private fun header(t: String) = root.addView(text(t, 22f, TEXT).apply {
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(8), 0, dp(6))
    })

    private fun text(t: String, size: Float, color: Int) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
    }

    private fun lyricLine(size: Float, color: Int) = text("", size, color).apply {
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun button(t: String, primary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 15f
        setTextColor(if (primary) BG else TEXT)
        background = rounded(if (primary) ACCENT else SURFACE, 12)
        stateListAnimator = null
        minHeight = dp(48)
        setOnClickListener { onClick() }
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
