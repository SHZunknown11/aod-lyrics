package dev.aodlyrics

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * Terms of Use and Privacy Policy, shown before first use and whenever the text changes.
 * "Agree and continue" works once the person has scrolled to the end. Agreeing is remembered on
 * the phone (and kept by backups and updates), so it's asked only once per version.
 *
 * Started with [EXTRA_READ_ONLY] from Settings, it's just the text with a Close button.
 */
class TermsActivity : Activity() {

    companion object {
        const val EXTRA_READ_ONLY = "read_only"
        private val BG = Color.parseColor("#0E0E12")
        private val CARD = Color.parseColor("#1A1A22")
        private val TEXT = Color.parseColor("#EDEDF2")
        private val DIM = Color.parseColor("#8A8A99")

        /** True when the person still has to accept the current terms. */
        fun needed(): Boolean = Prefs.consentVersion < RemoteConfig.termsVersion
    }

    private val accent get() = RemoteConfig.accent ?: Color.parseColor("#8AB4FF")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val readOnly = intent.getBooleanExtra(EXTRA_READ_ONLY, false)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }

        root.addView(TextView(this).apply {
            text = if (readOnly) "Terms and Privacy" else "Welcome to ${RemoteConfig.appName}"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT)
            setPadding(dp(22), dp(20), dp(22), dp(4))
        })
        root.addView(TextView(this).apply {
            text = if (readOnly) "Version ${Terms.VERSION}, effective ${Terms.EFFECTIVE}."
            else "Please read the Terms of Use and Privacy Policy. Scroll to the end to continue."
            textSize = 14f
            setTextColor(DIM)
            setPadding(dp(22), 0, dp(22), dp(12))
        })

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(6), dp(22), dp(24))
        }
        for ((heading, paragraph) in Terms.sections) {
            body.addView(TextView(this).apply {
                text = heading
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(TEXT)
                setPadding(0, dp(14), 0, dp(6))
            })
            body.addView(TextView(this).apply {
                text = paragraph
                textSize = 14f
                setTextColor(DIM)
                setLineSpacing(0f, 1.25f)
            })
        }
        body.addView(TextView(this).apply {
            text = "Version ${Terms.VERSION} · effective ${Terms.EFFECTIVE}"
            textSize = 12f
            setTextColor(DIM)
            setPadding(0, dp(18), 0, 0)
        })
        val scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(14))
            background = GradientDrawable().apply { setColor(CARD) }
        }
        fun pill(label: String, primary: Boolean) = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            setTextColor(if (primary) BG else TEXT)
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(if (primary) accent else Color.TRANSPARENT)
                if (!primary) setStroke(dp(1), DIM)
            }
            minHeight = dp(48)
        }

        if (readOnly) {
            footer.addView(pill("Close", true).apply { setOnClickListener { finish() } }, LinearLayout.LayoutParams(-1, -2))
        } else {
            val diag = Switch(this).apply {
                text = "Send anonymous diagnostics (crash reports and feature use, never lyrics or location). Optional."
                textSize = 13f
                setTextColor(TEXT)
                isChecked = Prefs.diagnosticsOptIn || RemoteConfig.flag("diagnostics_default", false)
                setPadding(0, 0, 0, dp(10))
            }
            footer.addView(diag)

            val agree = pill("Agree and continue", true).apply { isEnabled = false; alpha = 0.4f }
            val decline = pill("Decline", false)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(decline, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
            row.addView(agree, LinearLayout.LayoutParams(0, -2, 1.6f))
            footer.addView(row)

            // Unlock "Agree" at the end of the text (or straight away if it all fits on screen).
            fun checkEnd() {
                val atEnd = !scroll.canScrollVertically(1)
                if (atEnd && !agree.isEnabled) { agree.isEnabled = true; agree.alpha = 1f }
            }
            scroll.viewTreeObserver.addOnScrollChangedListener { checkEnd() }
            scroll.post { checkEnd() }

            agree.setOnClickListener {
                Prefs.diagnosticsOptIn = diag.isChecked
                Prefs.diagnosticsAsked = true
                Prefs.consentVersion = RemoteConfig.termsVersion
                Prefs.consentDirty = true
                if (!diag.isChecked) Telemetry.clear()
                SyncJob.schedule(this)
                SyncJob.soon(this)
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                finish()
            }
            decline.setOnClickListener {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Can't continue without agreeing")
                    .setMessage("AOD Lyrics can only be used after accepting the Terms and Privacy Policy. " +
                        "Nothing has been collected or sent. You can come back and read them again any time.")
                    .setPositiveButton("Read again", null)
                    .setNegativeButton("Close the app") { _, _ -> finishAffinity() }
                    .show()
            }
        }
        root.addView(footer)
        setContentView(root)
    }

    @Deprecated("Back closes the app until the terms are accepted")
    override fun onBackPressed() {
        if (intent.getBooleanExtra(EXTRA_READ_ONLY, false)) super.onBackPressed() else finishAffinity()
    }
}
