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

    /** Personal text shown on the fake AOD, like the phone's own AOD note. */
    var aodNote: String
        get() = sp.getString("aod_note", "") ?: ""
        set(v) = sp.edit().putString("aod_note", v).apply()

    /** Full effects (moving glow, spinning cover, smooth fill). Off = battery saver. */
    var aodAnimations: Boolean
        get() = sp.getBoolean("aod_anim", false)
        set(v) = sp.edit().putBoolean("aod_anim", v).apply()

    /** Per-song timing nudge in ms. Positive = lyrics appear earlier. */
    fun offsetFor(songId: String): Long = sp.getLong("off_" + sha1(songId), 0L)

    fun setOffset(songId: String, ms: Long) = sp.edit().putLong("off_" + sha1(songId), ms).apply()
}
