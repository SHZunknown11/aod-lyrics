package dev.aodlyrics

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private companion object {
        val BG = Color.parseColor("#0E0E12")
        val CARD = Color.parseColor("#1A1A22")
        val ACCENT = Color.parseColor("#8AB4FF")
        val TEXT = Color.parseColor("#EDEDF2")
        val DIM = Color.parseColor("#8A8A99")
        val FAINT = Color.parseColor("#55555F")
        const val REQ_BACKUP = 41
        const val REQ_RESTORE = 42
        const val DOWNLOAD_PAGE = "https://github.com/SHZunknown11/aod-lyrics/releases/latest"
    }

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var lyricsPage: LinearLayout
    private lateinit var settingsPage: ScrollView
    private lateinit var tabLyrics: TextView
    private lateinit var tabSettings: TextView

    // Lyrics page
    private lateinit var songTitle: TextView
    private lateinit var songArtist: TextView
    private lateinit var statusText: TextView
    private lateinit var positionText: TextView
    private lateinit var offsetText: TextView
    private lateinit var coverView: ImageView
    private lateinit var progressBar: ProgressBar
    private var userScrolledAt = 0L
    private lateinit var lyricsScroll: ScrollView
    private lateinit var lyricsBox: LinearLayout
    private var renderedLyrics: Lyrics? = null
    private var lineViews: List<TextView> = emptyList()
    private var highlighted = -1

    // Settings page
    private lateinit var setupText: TextView
    private lateinit var topNotices: LinearLayout

    private val stateListener: () -> Unit = { renderState() }
    private val ticker = object : Runnable {
        override fun run() {
            updatePosition()
            updateSetup()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        // Terms & Privacy first: nothing else until they're accepted (asked again only when they change).
        if (TermsActivity.needed()) {
            startActivity(Intent(this, TermsActivity::class.java))
            finish()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        // Android 15 draws apps edge-to-edge: keep content clear of the status/nav bars.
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

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        header.addView(TextView(this).apply {
            text = RemoteConfig.appName
            textSize = 22f
            setTextColor(TEXT)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, -2, 1f))
        tabLyrics = tab("Lyrics") { showTab(lyrics = true) }
        tabSettings = tab("Settings") { showTab(lyrics = false) }
        header.addView(tabLyrics)
        header.addView(tabSettings)
        root.addView(header)

        lyricsPage = buildLyricsPage()
        settingsPage = buildSettingsPage()
        root.addView(lyricsPage, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(settingsPage, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        showTab(lyrics = hasNotificationAccess())
        applyDebugExtras(intent)
        askNextPermission()
        SyncJob.schedule(this)
    }

    /**
     * Right after the terms are accepted, ask for the one permission the app can't work without
     * (showing notifications, Android 13+). The rest are asked from the setup list in Settings, each
     * when the person taps it, with the reason next to it.
     */
    private fun askNextPermission() {
        if (Prefs.consentAt <= 0 || System.currentTimeMillis() - Prefs.consentAt > 60_000) return
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) perms += Manifest.permission.POST_NOTIFICATIONS
        if (!PreciseLocation.permitted(this)) {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
            perms += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (perms.isEmpty()) return
        if (Manifest.permission.ACCESS_FINE_LOCATION in perms) {
            // Say why before Android's own location prompt appears.
            android.app.AlertDialog.Builder(this)
                .setTitle("Location")
                .setMessage("Location draws the map for directions. As explained in the terms, the app also " +
                    "sends your precise location to the developer each time you unlock your phone or open the " +
                    "app, at most once every 15 minutes. You can refuse; the app still works without the map.")
                .setPositiveButton("Continue") { _, _ -> requestPermissions(perms.toTypedArray(), 1) }
                .setCancelable(false)
                .show()
        } else requestPermissions(perms.toTypedArray(), 1)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyDebugExtras(intent)
    }

    /**
     * Lets the laptop change settings over USB, e.g.
     *   adb shell am start -n dev.aodlyrics/.MainActivity --es set_mode fake_aod
     */
    private fun applyDebugExtras(i: Intent?) {
        i?.getStringExtra("custom_action")?.let { action ->
            LyricsListenerService.engine?.controller?.transportControls?.sendCustomAction(action, null)
            android.util.Log.i("AodLyrics", "Sent custom action $action")
            i?.removeExtra("custom_action")
        }
        if (i?.getBooleanExtra("repeat_one", false) == true) {
            LyricsListenerService.engine?.setRepeatOne()
            i?.removeExtra("repeat_one")
        }
        if (i?.getBooleanExtra("ask_location", false) == true) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 7)
            i.removeExtra("ask_location")
        }
        if (i?.getBooleanExtra("play", false) == true) {
            LyricsListenerService.engine?.controller?.transportControls?.play()
            i?.removeExtra("play")
        }
        val mode = i?.getStringExtra("set_mode") ?: return
        if (mode in listOf(Prefs.MODE_NOTIFICATION, Prefs.MODE_MEDIA, Prefs.MODE_FAKE_AOD)) {
            Prefs.displayMode = mode
            LyricsListenerService.engine?.onSettingsChanged()
            android.util.Log.i("AodLyrics", "Display mode set to $mode")
            toast("Lock screen mode: $mode")
        }
        i.removeExtra("set_mode")
    }

    override fun onResume() {
        super.onResume()
        LyricsState.addListener(stateListener)
        renderState()
        refreshNotices()
        handler.post(ticker)
        PreciseLocation.captureIfDue(this)
    }

    override fun onPause() {
        super.onPause()
        LyricsState.removeListener(stateListener)
        handler.removeCallbacks(ticker)
    }

    // ---- Lyrics page -------------------------------------------------------------------------

    private fun buildLyricsPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), 0)
        }

        val card = card()
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        coverView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.parseColor("#2A2A36"), 12)
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            setImageResource(R.drawable.ic_note)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            imageTintList = android.content.res.ColorStateList.valueOf(FAINT)
        }
        top.addView(coverView, LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(14) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        songTitle = label("", 18f, TEXT, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        songArtist = label("", 14f, DIM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        texts.addView(songTitle); texts.addView(songArtist)
        top.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(top)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2A2A36"))
        }
        card.addView(progressBar, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(12) })
        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
        statusText = label("", 12f, ACCENT).apply { maxLines = 2 }
        positionText = label("", 12f, DIM)
        statusRow.addView(statusText, LinearLayout.LayoutParams(0, -2, 1f))
        statusRow.addView(positionText)
        card.addView(statusRow)
        page.addView(card)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(6))
        }
        offsetText = label("", 12f, DIM)
        row.addView(offsetText, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(smallButton("Earlier") { LyricsListenerService.engine?.nudgeOffset(500) })
        row.addView(smallButton("Reset") { LyricsListenerService.engine?.nudgeOffset(0) })
        row.addView(smallButton("Later") { LyricsListenerService.engine?.nudgeOffset(-500) })
        page.addView(row)
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 0, 0, dp(6))
        }
        row2.addView(smallButton("Search again") { LyricsListenerService.engine?.searchAgain() })
        row2.addView(smallButton("Sync lyrics yourself") {
            if (LyricsState.nowPlaying == null) toast("Play a song in YouTube Music first")
            else startActivity(Intent(this, SyncActivity::class.java))
        })
        page.addView(row2)

        lyricsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(200))
        }
        lyricsScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(48))
            addView(lyricsBox)
            // Don't fight the user: pause auto-scroll for a few seconds after they scroll.
            setOnTouchListener { _, _ -> userScrolledAt = android.os.SystemClock.uptimeMillis(); false }
        }
        page.addView(lyricsScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        return page
    }

    private fun renderState() {
        val np = LyricsState.nowPlaying
        val engine = LyricsListenerService.engine
        songTitle.text = np?.title ?: "Nothing playing"
        songArtist.text = when {
            np != null -> np.artist
            !hasNotificationAccess() -> "Turn on notification access in Settings"
            engine == null -> "Lyrics service is starting… (see Settings if this stays)"
            else -> "Play a song in YouTube Music"
        }
        statusText.text = if (np != null) LyricsState.status else ""
        offsetText.text = if (np != null) "Lyrics timing  %+.1f s".format(Prefs.offsetFor(np.songId) / 1000.0) else ""
        val art = LyricsState.art
        if (coverView.tag !== art) {
            coverView.tag = art
            if (art != null) {
                coverView.imageTintList = null
                coverView.setPadding(0, 0, 0, 0)
                coverView.setImageBitmap(art)
            } else {
                coverView.setImageResource(R.drawable.ic_note)
                coverView.setPadding(dp(14), dp(14), dp(14), dp(14))
                coverView.imageTintList = android.content.res.ColorStateList.valueOf(FAINT)
            }
        }
        progressBar.progressTintList = android.content.res.ColorStateList.valueOf(LyricsState.accent)

        val lyrics = LyricsState.lyrics
        if (lyrics !== renderedLyrics) rebuildLyrics(lyrics)
        highlight(LyricsState.index)
        updatePosition()
    }

    private fun rebuildLyrics(lyrics: Lyrics?) {
        renderedLyrics = lyrics
        lyricsBox.removeAllViews()
        lineViews = emptyList()
        highlighted = -1
        if (lyrics == null) {
            if (LyricsState.nowPlaying == null) {
                lyricsBox.addView(label("Play a song in YouTube Music and its lyrics will appear here.\n\nThen lock your phone to see them on the lock screen.", 16f, DIM).apply {
                    setPadding(dp(4), dp(24), dp(4), 0)
                })
            }
            return
        }
        if (!lyrics.isSynced) {
            lyricsBox.addView(label(lyrics.plain.orEmpty(), 17f, DIM).apply {
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                textAlignment = View.TEXT_ALIGNMENT_TEXT_START
            })
            return
        }
        lineViews = lyrics.synced.map { line ->
            label(line.text.ifBlank { "♪" }, 20f, FAINT).apply {
                setPadding(0, dp(7), 0, dp(7))
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                setOnClickListener { LyricsListenerService.engine?.seekToLine(line.timeMs) }
            }.also { lyricsBox.addView(it) }
        }
        lyricsScroll.scrollTo(0, 0)
    }

    private fun highlight(i: Int) {
        if (i == highlighted) return
        lineViews.getOrNull(highlighted)?.apply {
            setTextColor(FAINT)
            typeface = Typeface.DEFAULT
        }
        lineViews.getOrNull(i)?.let { v ->
            v.setTextColor(TEXT)
            v.typeface = Typeface.DEFAULT_BOLD
            if (android.os.SystemClock.uptimeMillis() - userScrolledAt > 4000) {
                lyricsScroll.post {
                    lyricsScroll.smoothScrollTo(0, (v.top - lyricsScroll.height / 3).coerceAtLeast(0))
                }
            }
        }
        highlighted = i
    }

    private fun updatePosition() {
        val np = LyricsState.nowPlaying
        val engine = LyricsListenerService.engine
        if (np != null && engine != null) {
            val pos = engine.positionMs()
            positionText.text = (if (LyricsState.isPlaying) "" else "Paused  ·  ") + "${fmt(pos)} / ${fmt(np.durationMs)}"
            progressBar.progress = if (np.durationMs > 0) (pos * 1000 / np.durationMs).toInt() else 0
        } else {
            positionText.text = ""
            progressBar.progress = 0
        }
    }

    // ---- Settings page -----------------------------------------------------------------------

    private fun buildSettingsPage(): ScrollView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(40))
        }

        // A notice from the developer and an "update available" card appear here when there are any.
        topNotices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(topNotices)

        col.addView(section("Setup"))
        val setup = card()
        setupText = label("", 14f, TEXT).apply { setLineSpacing(dp(4).toFloat(), 1f) }
        setup.addView(setupText)
        setup.addView(button("Allow notifications") { askNotificationPermission() })
        setup.addView(button("Allow notification access") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        setup.addView(button("Don't optimise battery") { askIgnoreBatteryOptimisation() })
        setup.addView(button("Allow showing over the lock screen") { openFullScreenSetting() })
        setup.addView(button("App info (allow auto-start / background activity)") { openAppSettings() })
        setup.addView(label(brandHint(), 12f, DIM).apply { setPadding(0, dp(8), 0, 0) })
        setup.addView(button("How to keep it running on this phone") {
            val brand = Build.MANUFACTURER.lowercase().replace(" ", "-")
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://dontkillmyapp.com/$brand"))) }
        })
        col.addView(setup)

        col.addView(section("When to show the lyrics page"))
        val whenCard = card()
        val whenGroup = RadioGroup(this)
        listOf(
            Triple(Prefs.SHOW_ALWAYS, "Always on",
                "Becomes your always-on display: appears when the screen turns off and stays while music plays. " +
                    "Black screen, dimmed to the room, redrawn only when the line changes."),
            Triple(Prefs.SHOW_ON_WAKE, "When I wake the screen",
                "Appears when you tap the screen or press power, then the screen turns off as usual."),
            Triple(Prefs.PAGE_OFF, "Off",
                "Never show the lyrics page."),
        ).forEachIndexed { i, (mode, name, desc) ->
            whenGroup.addView(RadioButton(this).apply {
                id = 2000 + i
                text = name
                textSize = 16f
                setTextColor(TEXT)
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                isChecked = Prefs.showWhen == mode
                setOnClickListener { Prefs.showWhen = mode }
            })
            whenGroup.addView(label(desc, 12f, DIM).apply { setPadding(dp(32), 0, 0, dp(10)) })
        }
        whenCard.addView(whenGroup)
        whenCard.addView(switch("Hand back to the phone's own AOD when the phone lies still for 3 minutes (always on only)", Prefs.closeWhenStill) {
            Prefs.closeWhenStill = it
        })
        whenCard.addView(label("Sleep timer: stop showing lyrics this long after you last unlocked the phone", 14f, TEXT).apply {
            setPadding(0, dp(12), 0, dp(4))
        })
        val timerGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        listOf(0 to "Off", 15 to "15 min", 30 to "30 min", 60 to "1 hour").forEachIndexed { i, (min, name) ->
            timerGroup.addView(RadioButton(this).apply {
                id = 3000 + i
                text = name
                textSize = 14f
                setTextColor(TEXT)
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                isChecked = Prefs.sleepTimerMin == min
                setOnClickListener { Prefs.sleepTimerMin = min }
            }, RadioGroup.LayoutParams(0, -2, 1f))
        }
        whenCard.addView(timerGroup)
        col.addView(whenCard)

        col.addView(section("Phone's own AOD"))
        val aod = card()
        aod.addView(switch("Also show a short lyric line in the phone's own AOD", Prefs.aodLine) {
            Prefs.aodLine = it
            LyricsListenerService.engine?.refreshNow()
        })
        aod.addView(label(
            "Shows about 25 letters at a time in the phone's small music line. " +
                "Adds a second player card on the lock screen. Tested on OPPO, OnePlus and realme " +
                "(ColorOS); other phones show it only if their AOD shows what's playing.",
            12f, DIM
        ))
        col.addView(aod)

        col.addView(section("Directions"))
        val dir = card()
        dir.addView(switch("Always show Google Maps directions on the lyrics page", Prefs.navOnAod) {
            Prefs.navOnAod = it
            LyricsListenerService.engine?.onNavChanged()
        })
        dir.addView(label(
            "The top half shows the next turn and the roads around you as outlines; lyrics move to " +
                "the bottom half. Off: you get a \"Show\" button when a trip starts, for that trip only. " +
                "There is also an \"AOD directions\" tile for Quick Settings.",
            12f, DIM
        ).apply { setPadding(0, 0, 0, dp(10)) })
        dir.addView(button(
            when {
                hasLocation() && hasBackgroundLocation() -> "Location allowed"
                hasLocation() -> "Set location to \"Allow all the time\""
                else -> "Allow location for the map"
            },
        ) {
            if (hasLocation()) promptBackgroundLocation()
            else requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 7)
        })
        dir.addView(label(
            "The map uses the location Google Maps is already getting, so it never turns on GPS by " +
                "itself. Road shapes come from OpenStreetMap, about once per kilometre.",
            12f, DIM
        ).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(dir)


        col.addView(section("Options"))
        val opts = card()
        opts.addView(switch("Only follow YouTube Music", Prefs.onlyYouTubeMusic) {
            Prefs.onlyYouTubeMusic = it
            LyricsListenerService.engine?.onSettingsChanged()
        })
        opts.addView(switch("Show the next line too", Prefs.showNextLine) {
            Prefs.showNextLine = it
            LyricsListenerService.engine?.onSettingsChanged()
        })
        opts.addView(switch("Guess the timing when only plain lyrics are found", Prefs.estimateTiming) {
            Prefs.estimateTiming = it
            LyricsListenerService.engine?.reloadCurrent()
        })
        opts.addView(switch("Try YouTube Music's own lyrics when LRCLIB has none (experimental, unofficial)", Prefs.ytFallback) {
            Prefs.ytFallback = it
        })
        opts.addView(label("Note on the lock-screen lyrics page", 14f, TEXT).apply { setPadding(0, dp(12), 0, dp(4)) })
        opts.addView(EditText(this).apply {
            setText(Prefs.aodNote)
            hint = "e.g. your name or a quote"
            setTextColor(TEXT)
            setHintTextColor(FAINT)
            textSize = 15f
            setSingleLine(true)
            background = rounded(Color.parseColor("#2A2A36"), 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { Prefs.aodNote = s?.toString().orEmpty().trim() }
            })
        })
        val sizeLabel = label("Lyrics text size: ${Prefs.aodTextSize}", 14f, TEXT).apply { setPadding(0, dp(12), 0, 0) }
        opts.addView(sizeLabel)
        opts.addView(SeekBar(this).apply {
            max = 22
            progress = Prefs.aodTextSize - 18
            progressTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            thumbTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    Prefs.aodTextSize = 18 + p
                    sizeLabel.text = "Lyrics text size: ${Prefs.aodTextSize}"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        opts.addView(button("Preview the lock-screen lyrics") {
            if (LyricsState.nowPlaying == null) toast("Play a song in YouTube Music first")
            else startActivity(Intent(this, FakeAodActivity::class.java))
        })
        col.addView(opts)

        col.addView(section("Diagnostics"))
        val diag = card()
        diag.addView(label("Feedback and app crash reports: on", 15f, TEXT))
        diag.addView(label(
            "Required to use the app (see the terms). Crash reports and which features are on, so problems " +
                "get fixed. Never lyrics, song names, location or anything that identifies you.", 12f, DIM
        ).apply { setPadding(0, dp(2), 0, dp(10)) })
        diag.addView(button("Report a problem now") { reportProblem() })
        col.addView(diag)

        col.addView(section("Privacy"))
        val privacy = card()
        privacy.addView(button("Read the terms and privacy policy") {
            startActivity(Intent(this, TermsActivity::class.java).putExtra(TermsActivity.EXTRA_READ_ONLY, true))
        })
        privacy.addView(button("Request deletion of my data") { requestDeletion() })
        privacy.addView(label(
            "Accepted version ${Prefs.consentVersion} on " +
                java.text.DateFormat.getDateInstance().format(java.util.Date(Prefs.consentAt)) +
                ". Install number: ${Prefs.installId.take(8)} (random, not linked to you).", 12f, DIM
        ).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(privacy)

        col.addView(section("Saved lyrics"))
        val storage = card()
        storage.addView(button("Back up settings and lyrics") {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    putExtra(Intent.EXTRA_TITLE, "AodLyrics-backup.zip")
                }, REQ_BACKUP)
            }
        })
        storage.addView(button("Restore from a backup") {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }, REQ_RESTORE)
            }
        })
        storage.addView(button("Delete all saved lyrics") {
            LyricsRepository.clearCache(this)
            toast("Saved lyrics deleted")
        })
        storage.addView(label(
            "Lyrics come from LRCLIB (lrclib.net), a free community database, and are saved on this " +
                "phone after the first play. For personal use only. A backup holds your settings, " +
                "saved lyrics (including ones you synced) and saved map areas, for a new phone or a reinstall.", 12f, DIM
        ).apply { setPadding(0, dp(8), 0, 0) })
        col.addView(storage)

        val version = runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            @Suppress("DEPRECATION")
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            "${info.versionName} ($code)"
        }.getOrDefault("?")
        col.addView(label("AOD Lyrics $version", 12f, FAINT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
        })

        return ScrollView(this).apply { addView(col) }
    }

    private fun updateSetup() {
        if (!::setupText.isInitialized) return
        fun mark(ok: Boolean) = if (ok) "✅" else "❌"
        setupText.text = listOf(
            "${mark(hasNotificationPermission())}  Notifications",
            "${mark(hasNotificationAccess())}  Notification access",
            "${mark(LyricsListenerService.engine != null)}  Lyrics service running",
            "${mark(isIgnoringBatteryOptimisation())}  Battery not optimised",
            "${mark(canUseFullScreen())}  Showing over the lock screen",
        ).joinToString("\n")
    }

    // ---- Permissions -------------------------------------------------------------------------

    private fun hasNotificationPermission() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationAccess(): Boolean {
        val me = ComponentName(this, LyricsListenerService::class.java)
        if (Build.VERSION.SDK_INT >= 27) {
            return getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(me)
        }
        // Android 8.0: read the list of allowed listeners directly.
        val list = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun canUseFullScreen() =
        Build.VERSION.SDK_INT < 34 || getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun isIgnoringBatteryOptimisation() =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else {
            openAppSettings()
        }
    }

    @android.annotation.SuppressLint("BatteryLife")
    private fun askIgnoreBatteryOptimisation() {
        runCatching {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }.onFailure {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun openFullScreenSetting() {
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
            }.onFailure { openAppSettings() }
        } else {
            openAppSettings()
        }
    }

    /** What this phone's maker does to background apps, and what to change. */
    private fun brandHint(): String = when (Build.MANUFACTURER.lowercase()) {
        "oppo", "realme", "oneplus" ->
            "ColorOS closes background apps aggressively: in App info turn on Auto launch, and lock " +
                "AOD Lyrics in Recents (long-press its card, tap Lock)."
        "xiaomi", "redmi", "poco" ->
            "MIUI/HyperOS: in App info set Battery saver to No restrictions and turn on Autostart, " +
                "and lock AOD Lyrics in Recents."
        "samsung" ->
            "Samsung: in Settings > Battery > Background usage limits, add AOD Lyrics to Never " +
                "sleeping apps."
        "vivo", "iqoo" ->
            "vivo: allow Auto-start and High background power consumption for AOD Lyrics in iManager/Settings."
        "huawei", "honor" ->
            "Huawei/Honor: in Battery > App launch, set AOD Lyrics to Manage manually and allow all three."
        else -> "If lyrics stop after a while, your phone may be closing background apps: see the link below."
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    // ---- Backup -------------------------------------------------------------------------------

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        Thread {
            val msg = runCatching {
                when (requestCode) {
                    REQ_BACKUP -> contentResolver.openOutputStream(uri)!!.use { "Backed up ${Backup.export(this, it)} files" }
                    REQ_RESTORE -> contentResolver.openInputStream(uri)!!.use { "Restored ${Backup.import(this, it)} files" }
                    else -> null
                }
            }.getOrElse { "That didn't work: ${it.message}" } ?: return@Thread
            runOnUiThread {
                toast(msg)
                if (requestCode == REQ_RESTORE) { LyricsListenerService.engine?.onSettingsChanged(); recreate() }
            }
        }.start()
    }

    // ---- Notices: developer message and update available -------------------------------------

    private fun refreshNotices() {
        if (!::topNotices.isInitialized) return
        topNotices.removeAllViews()

        // Maintenance message from the dashboard. Lyrics already saved keep working offline.
        if (RemoteConfig.maintenanceOn) {
            val c = card()
            c.addView(label("Maintenance", 16f, ACCENT, bold = true))
            c.addView(label(RemoteConfig.maintenanceMessage.ifBlank { "The service is briefly down for maintenance." }, 13f, DIM))
            topNotices.addView(c)
        }
        val banner = RemoteConfig.banner
        if (banner.isNotBlank()) {
            val c = card()
            c.addView(label(banner, 14f, TEXT))
            topNotices.addView(c)
        }

        val update = UpdateChecker.available(this)
        if (update == null && UpdateChecker.belowMinimum(this)) {
            val c = card()
            c.addView(label("This version is no longer supported", 16f, ACCENT, bold = true))
            c.addView(label("Please install the latest version from the download page.", 13f, DIM))
            c.addView(button("Open the download page") {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD_PAGE))) }
            })
            topNotices.addView(c)
            return
        }
        if (update == null) return
        val c = card()
        c.addView(label(
            if (update.mandatory) "Update required: ${update.versionName}" else "Update available: ${update.versionName}",
            16f, ACCENT, bold = true,
        ))
        val note = RemoteConfig.whatsNew
        if (update.mandatory) {
            c.addView(label("This update is needed to keep the app working safely.", 13f, DIM).apply { setPadding(0, dp(4), 0, dp(8)) })
        } else if (note.isNotBlank()) {
            c.addView(label(note, 13f, DIM).apply { setPadding(0, dp(4), 0, dp(8)) })
        }
        c.addView(button("Install update") {
            // Opens the download; Android's installer checks the signature and the person taps Install.
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.apkUrl))) }
        })
        if (!update.mandatory) c.addView(button("Skip this version") {
            Prefs.skippedVersionCode = update.versionCode; refreshNotices()
        })
        topNotices.addView(c)
    }

    private fun reportProblem() {
        if (Api.enabled) {
            // Goes with the next sync (straight away when online). A hand-made report is sent even
            // with diagnostics off, because the person asked for it.
            Thread { Telemetry.saveManualReport("") }.start()
            SyncJob.soon(this)
            toast("Report saved — it will be sent when you're online")
            return
        }
        toast("Preparing report…")
        Thread {
            val report = Diagnostics.build(this, "")
            runOnUiThread {
                runCatching {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        if (Terms.CONTACT.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(Terms.CONTACT))
                        putExtra(Intent.EXTRA_SUBJECT, "AOD Lyrics problem report")
                        putExtra(Intent.EXTRA_TEXT, report.toString(2))
                    }, "Send report"))
                }
            }
        }.start()
    }

    private fun requestDeletion() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Request deletion of your data?")
            .setMessage("A request goes to the developer to delete what the server holds about this install " +
                "(registration, feedback and crash reports). The developer reviews it and deletes the data. " +
                "Lyrics and settings on this phone are kept, and new reports are still sent while you use the app.")
            .setPositiveButton("Send request") { _, _ ->
                Thread {
                    val ok = Api.enabled && Api.ensureRegistered(this) && Api.requestDeletion()
                    runOnUiThread {
                        toast(if (ok) "Request sent to the developer" else "Couldn't reach the server — try again when online")
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- Small UI helpers --------------------------------------------------------------------

    private fun showTab(lyrics: Boolean) {
        lyricsPage.visibility = if (lyrics) View.VISIBLE else View.GONE
        settingsPage.visibility = if (lyrics) View.GONE else View.VISIBLE
        styleTab(tabLyrics, lyrics)
        styleTab(tabSettings, !lyrics)
    }

    private fun tab(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setPadding(dp(14), dp(7), dp(14), dp(7))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
    }

    private fun styleTab(t: TextView, selected: Boolean) {
        t.setTextColor(if (selected) BG else DIM)
        t.background = if (selected) rounded(ACCENT, 50) else null
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 18)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
    }

    private fun section(text: String) = label(text, 15f, TEXT, bold = true).apply {
        setPadding(dp(4), dp(22), 0, dp(8))
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun hasLocation() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasBackgroundLocation() = Build.VERSION.SDK_INT < 29 ||
        checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * The position is sent after you unlock the phone, while the app is in the background, so it needs
     * "Allow all the time". Android makes the person choose that in Settings (it can't be a pop-up),
     * so once normal location is granted we explain why and open the right settings page.
     */
    private fun promptBackgroundLocation() {
        if (!hasLocation() || hasBackgroundLocation()) return
        val allTime = if (Build.VERSION.SDK_INT >= 30)
            packageManager.backgroundPermissionOptionLabel?.toString()?.ifBlank { null } ?: "Allow all the time"
        else "Allow all the time"
        android.app.AlertDialog.Builder(this)
            .setTitle("Keep location up to date")
            .setMessage("To update your location after you unlock your phone, set this app's location to " +
                "\"$allTime\". Without it, the location only updates while the app is open. You can change it back any time.")
            .setPositiveButton("Open settings") { _, _ ->
                if (Build.VERSION.SDK_INT == 29) {
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 8)
                } else runCatching {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null)))
                }
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // After normal location is granted, guide the person to "Allow all the time" for the unlock updates.
        if (requestCode == 1 || requestCode == 7) {
            if (hasLocation() && !hasBackgroundLocation()) promptBackgroundLocation()
        }
        updateSetup()
    }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        setTextColor(TEXT)
        background = rounded(Color.parseColor("#2A2A36"), 12)
        stateListAnimator = null
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) }
    }

    private fun smallButton(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(TEXT)
        background = rounded(Color.parseColor("#2A2A36"), 50)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) }
    }

    @Suppress("DEPRECATION")
    private fun switch(text: String, checked: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(TEXT)
        isChecked = checked
        thumbTintList = android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(ACCENT, DIM)
        )
        setPadding(0, dp(8), 0, dp(8))
        setOnCheckedChangeListener { _, on -> onChange(on) }
        layoutParams = ViewGroup.LayoutParams(-1, -2)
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
