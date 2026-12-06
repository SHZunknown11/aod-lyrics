package dev.aodlyrics

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    const val MODE_NOTIFICATION = "notification"
    const val MODE_MEDIA = "media"
    const val MODE_FAKE_AOD = "fake_aod"

    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        if (!::sp.isInitialized) {
            sp = context.applicationContext.getSharedPreferences("aod_lyrics", Context.MODE_PRIVATE)
            // 0.8.0: the full lyrics page is the always-on display again; the small line in the
            // phone's own AOD becomes opt-in. Applied once, so later choices are kept.
            if (!sp.getBoolean("v8_defaults", false)) {
                sp.edit()
                    .putString("page_mode", SHOW_ALWAYS)
                    .putBoolean("aod_line", false)
                    .putBoolean("v8_defaults", true)
                    .apply()
            }
        }
    }

    /** How the current line is shown on the lock screen / AOD. */
    var displayMode: String
        get() = sp.getString("display_mode", MODE_FAKE_AOD) ?: MODE_FAKE_AOD
        set(v) = sp.edit().putString("display_mode", v).apply()

    /** Ignore other players (e.g. WhatsApp voice notes, YouTube videos). */
    var onlyYouTubeMusic: Boolean
        get() = sp.getBoolean("only_ytm", true)
        set(v) = sp.edit().putBoolean("only_ytm", v).apply()

    var showNextLine: Boolean
        get() = sp.getBoolean("show_next", true)
        set(v) = sp.edit().putBoolean("show_next", v).apply()

    /** Experimental and unofficial: ask YouTube Music when LRCLIB has nothing synced. */
    var ytFallback: Boolean
        get() = sp.getBoolean("yt_fallback", false)
        set(v) = sp.edit().putBoolean("yt_fallback", v).apply()

    var aodTextSize: Int
        get() = sp.getInt("aod_text_size", 28)
        set(v) = sp.edit().putInt("aod_text_size", v).apply()

    const val SHOW_ALWAYS = "always"
    const val SHOW_ON_WAKE = "on_wake"
    const val PAGE_OFF = "off"

    /**
     * The full lyrics page. Always: appears whenever the screen turns off. On wake: only when you
     * wake the screen. Off: never (the AOD line is enough).
     */
    var showWhen: String
        get() = sp.getString("page_mode", SHOW_ALWAYS) ?: SHOW_ALWAYS
        set(v) = sp.edit().putString("page_mode", v).apply()

    /**
     * The current lyric line in the phone's own always-on display. Works by giving the system a
     * second player whose "song title" is the lyric line (see MediaTitleDisplay).
     */
    var aodLine: Boolean
        get() = sp.getBoolean("aod_line", false)
        set(v) = sp.edit().putBoolean("aod_line", v).apply()

    /** Show Google Maps directions in the AOD line while it navigates. */
    var navOnAod: Boolean
        get() = sp.getBoolean("nav_on_aod", false)
        set(v) = sp.edit().putBoolean("nav_on_aod", v).apply()

    /** Hand back to the phone's own AOD when the phone lies still for a few minutes. */
    var closeWhenStill: Boolean
        get() = sp.getBoolean("close_still", true)
        set(v) = sp.edit().putBoolean("close_still", v).apply()

    /** Stop showing the page this many minutes after the phone was last unlocked. 0 = off. */
    var sleepTimerMin: Int
        get() = sp.getInt("sleep_timer", 0)
        set(v) = sp.edit().putInt("sleep_timer", v).apply()

    /** Guess line timing when only plain lyrics exist. */
    var estimateTiming: Boolean
        get() = sp.getBoolean("estimate_timing", true)
        set(v) = sp.edit().putBoolean("estimate_timing", v).apply()

    /** Personal text shown on the fake AOD, like the phone's own AOD note. */
    var aodNote: String
        get() = sp.getString("aod_note", "") ?: ""
        set(v) = sp.edit().putString("aod_note", v).apply()

    /** Per-song timing nudge in ms. Positive = lyrics appear earlier. */
    fun offsetFor(songId: String): Long = sp.getLong("off_" + sha1(songId), 0L)

    fun setOffset(songId: String, ms: Long) = sp.edit().putLong("off_" + sha1(songId), ms).apply()

    // ---- Diagnostics (opt-in) ----------------------------------------------------------------

    /** Whether the person has been asked yet about sending diagnostics. */
    var diagnosticsAsked: Boolean
        get() = sp.getBoolean("diag_asked", false)
        set(v) = sp.edit().putBoolean("diag_asked", v).apply()

    /** Whether the person agreed to send anonymous diagnostics to the developer. Off by default. */
    var diagnosticsOptIn: Boolean
        get() = sp.getBoolean("diag_optin", false)
        set(v) = sp.edit().putBoolean("diag_optin", v).apply()

    /**
     * A random id made on this install, so repeated reports from one phone can be grouped without
     * any real identity. Not tied to the person, the phone's hardware ids, or any account.
     */
    val installId: String
        get() {
            var id = sp.getString("install_id", null)
            if (id == null) {
                id = java.util.UUID.randomUUID().toString().take(8)
                sp.edit().putString("install_id", id).apply()
            }
            return id
        }

    // ---- Updates and remote config -----------------------------------------------------------

    /** A version the person chose to skip, so the update card doesn't nag. */
    var skippedVersionCode: Int
        get() = sp.getInt("skip_version", 0)
        set(v) = sp.edit().putInt("skip_version", v).apply()

    /** The last config.json fetched, cached so the app has it offline. */
    var cachedConfig: String
        get() = sp.getString("config_cache", "") ?: ""
        set(v) = sp.edit().putString("config_cache", v).apply()
}
