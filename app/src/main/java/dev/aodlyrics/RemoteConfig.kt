package dev.aodlyrics

import android.content.Context
import android.util.Log
import org.json.JSONObject

/**
 * A small settings file the developer hosts, so a few things can change without shipping a new
 * app: a notice to show, feature switches, where diagnostics go, and what the newest version is.
 *
 * It lives at [CONFIG_URL] (a plain file on GitHub the developer edits). Fetched on launch, then
 * kept on the phone so the app still has the last copy offline. Nothing here is required: every
 * value falls back to a sensible default.
 */
object RemoteConfig {
    private const val TAG = "AodLyrics"
    // A plain file in the repo. Edit it on GitHub and every phone picks it up within a day.
    const val CONFIG_URL = "https://raw.githubusercontent.com/SHZunknown11/aod-lyrics/main/config.json"

    @Volatile private var json: JSONObject = JSONObject()

    fun load(context: Context) {
        Prefs.init(context)
        // Start from the last saved copy so values are there before the network answers.
        runCatching { json = JSONObject(Prefs.cachedConfig) }
        Thread {
            runCatching {
                val res = Http.request(CONFIG_URL, readTimeoutMs = 8000)
                if (res.code == 200 && res.body.trimStart().startsWith("{")) {
                    json = JSONObject(res.body)
                    Prefs.cachedConfig = res.body
                    Log.i(TAG, "Config loaded")
                }
            }.onFailure { Log.w(TAG, "Config fetch failed: $it") }
        }.start()
    }

    /** A one-line notice to show at the top of the app, or empty for none. */
    val banner: String get() = json.optString("banner", "")

    /** Where diagnostics are sent (the developer's Cloudflare Worker). Empty = share instead. */
    val diagnosticsUrl: String get() = json.optString("diagnostics_url", "")

    /** The newest version the developer has published. */
    val latestVersionCode: Int get() = json.optInt("latest_version_code", 0)
    val latestVersionName: String get() = json.optString("latest_version_name", "")
    val updateNote: String get() = json.optString("update_note", "")
    val apkUrl: String get() = json.optString(
        "apk_url",
        "https://github.com/SHZunknown11/aod-lyrics/releases/latest/download/AodLyrics.apk",
    )

    /** Feature switches, default on/off matching the app's own defaults. */
    fun flag(name: String, default: Boolean): Boolean = json.optBoolean(name, default)
}
