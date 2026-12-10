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
     * A random id made on this install (a UUID), so one phone's reports can be grouped without any
     * real identity. Not tied to the person, the phone's hardware ids, or any account. Older
     * versions kept a short id; it's replaced by a full one the first time it's read.
     */
    val installId: String
        get() {
            var id = sp.getString("install_id", null)
            if (id == null || id.length != 36) {
                id = java.util.UUID.randomUUID().toString()
                sp.edit().putString("install_id", id).remove("device_token").apply()
            }
            return id
        }

    // ---- Terms & Privacy consent ---------------------------------------------------------------

    /** The Terms & Privacy version the person agreed to (0 = never). Kept across updates. */
    var consentVersion: Int
        get() = sp.getInt("consent_version", 0)
        set(v) = sp.edit().putInt("consent_version", v).putLong("consent_at", System.currentTimeMillis()).apply()

    val consentAt: Long get() = sp.getLong("consent_at", 0L)

    /** True while the latest consent choices still have to reach the developer's server. */
    var consentDirty: Boolean
        get() = sp.getBoolean("consent_dirty", false)
        set(v) = sp.edit().putBoolean("consent_dirty", v).apply()

    // ---- Developer server --------------------------------------------------------------------

    /** Proof this install registered with the server (install id + server signature). */
    var deviceToken: String
        get() = sp.getString("device_token", "") ?: ""
        set(v) = sp.edit().putString("device_token", v).apply()

    /** The app version that last registered, so an update re-registers once. */
    var registeredCode: Int
        get() = sp.getInt("registered_code", 0)
        set(v) = sp.edit().putInt("registered_code", v).apply()

    /** When the last precise location fix was taken, and a fix still to be sent (JSON). */
    var lastLocationAt: Long
        get() = sp.getLong("location_at", 0L)
        set(v) = sp.edit().putLong("location_at", v).apply()

    var pendingLocation: String
        get() = sp.getString("pending_location", "") ?: ""
        set(v) = sp.edit().putString("pending_location", v).apply()

    /** Turn the phone's own AOD off while music plays (needs a one-time USB grant). */
    var aodOffWhilePlaying: Boolean
        get() = sp.getBoolean("aod_off_playing", true)
        set(v) = sp.edit().putBoolean("aod_off_playing", v).apply()

    /** The phone's AOD settings as they were before we turned AOD off (empty = nothing to restore). */
    var aodSaved: String
        get() = sp.getString("aod_saved", "") ?: ""
        set(v) = sp.edit().putString("aod_saved", v).apply()

    var registeredAt: Long
        get() = sp.getLong("registered_at", 0L)
        set(v) = sp.edit().putLong("registered_at", v).apply()

    /** A different server address, for testing only (set over USB). Empty = the built-in one. */
    var apiBaseOverride: String
        get() = sp.getString("api_base", "") ?: ""
        set(v) = sp.edit().putString("api_base", v).apply()

    /** The last signed settings file that passed the signature check, and its version. */
    var verifiedConfig: String
        get() = sp.getString("verified_config", "") ?: ""
        set(v) = sp.edit().putString("verified_config", v).apply()

    var configVersion: Int
        get() = sp.getInt("config_version", 0)
        set(v) = sp.edit().putInt("config_version", v).apply()

    var lastConfigFetch: Long
        get() = sp.getLong("config_fetched", 0L)
        set(v) = sp.edit().putLong("config_fetched", v).apply()

    var lastDeviceReport: Long
        get() = sp.getLong("device_reported", 0L)
        set(v) = sp.edit().putLong("device_reported", v).apply()

    /** The newest update the server offered, as JSON (empty = none). */
    var pendingUpdate: String
        get() = sp.getString("pending_update", "") ?: ""
        set(v) = sp.edit().putString("pending_update", v).apply()

    // ---- Updates -----------------------------------------------------------------------------

    /** A version the person chose to skip, so the update card doesn't nag. */
    var skippedVersionCode: Int
        get() = sp.getInt("skip_version", 0)
        set(v) = sp.edit().putInt("skip_version", v).apply()
}
