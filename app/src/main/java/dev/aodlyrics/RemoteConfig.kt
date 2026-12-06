package dev.aodlyrics

import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Settings the developer can change from the dashboard without shipping a new app: feature
 * switches, branding, notices, maintenance mode, minimum supported version, which servers to use,
 * and how often to sync.
 *
 * The file comes from the developer's server ([Api]) and is signed there with a private key that
 * never leaves the server. The app only accepts it when the signature matches the public key
 * built into the app ([PUBLIC_KEY]), so nobody in between (or a fake server) can change what the
 * app does. A newer version number is required too, so an old file can't be replayed. The last
 * good copy is kept on the phone, and every value has a safe default for when there's none.
 */
object RemoteConfig {
    private const val TAG = "AodLyrics"

    /** The developer's config-signing public key (ECDSA P-256, X.509 DER, Base64). */
    private const val PUBLIC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE8WmYUasDO0GYqs/Ln8Ubq6zombXCO0nJSK6gtcYq0efYkEu2YGcPpHxSqfCDi/MrbeIvpncvdtFaFjcKfnjFlg=="

    @Volatile private var json: JSONObject = JSONObject()

    /** Loads the last verified copy saved on the phone. Called at app start (no network). */
    fun loadCached() {
        val saved = Prefs.verifiedConfig
        if (saved.isNotBlank()) runCatching { json = JSONObject(saved) }
    }

    /**
     * Accepts a config from the server if its signature is good and it's newer than what we have.
     * [canonical] is the exact text that was signed. Returns true when it was taken.
     */
    fun accept(version: Int, canonical: String, signatureB64: String): Boolean {
        if (version <= 0 || canonical.isBlank()) return false
        if (version < Prefs.configVersion) {
            Log.w(TAG, "Config v$version is older than v${Prefs.configVersion}; ignored")
            return false
        }
        if (!verify(canonical, signatureB64)) {
            Log.w(TAG, "Config v$version failed the signature check; ignored")
            Telemetry.track("api_error", JSONObject().put("what", "config_signature"))
            return false
        }
        val parsed = runCatching { JSONObject(canonical) }.getOrNull() ?: return false
        json = parsed
        Prefs.verifiedConfig = canonical
        Prefs.configVersion = version
        Log.i(TAG, "Config v$version verified and applied")
        return true
    }

    fun verify(message: String, signatureB64: String): Boolean = runCatching {
        val key = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(Base64.decode(PUBLIC_KEY, Base64.DEFAULT)),
        )
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(message.toByteArray(Charsets.UTF_8))
            verify(Base64.decode(signatureB64, Base64.DEFAULT))
        }
    }.getOrDefault(false)

    private fun section(name: String): JSONObject = json.optJSONObject(name) ?: JSONObject()

    // ---- Feature switches --------------------------------------------------------------------

    /** A switch from the dashboard, or [default] when the developer hasn't set it. */
    fun flag(name: String, default: Boolean): Boolean {
        val f = section("flags")
        if (!f.has(name)) return default
        return when (val v = f.opt(name)) {
            is Boolean -> v
            is JSONObject -> v.optBoolean("enabled", default)
            else -> default
        }
    }

    // ---- Branding and notices ----------------------------------------------------------------

    val appName: String get() = section("branding").optString("app_name", "AOD Lyrics").ifBlank { "AOD Lyrics" }

    /** The accent colour, or null to keep the built-in one. */
    val accent: Int?
        get() = section("branding").optString("accent", "").takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) }
            ?.let { android.graphics.Color.parseColor(it) }

    /** A one-line notice to show at the top of the app, or empty for none. */
    val banner: String get() = section("content").optString("banner", "")

    val whatsNew: String get() = section("content").optString("whats_new", "")

    /** The Terms & Privacy version the developer requires; raising it asks everyone again. */
    val termsVersion: Int get() = section("content").optInt("terms_version", Terms.VERSION).coerceAtLeast(Terms.VERSION)

    // ---- Maintenance and versions ------------------------------------------------------------

    val maintenanceOn: Boolean get() = section("maintenance").optBoolean("on", false)
    val maintenanceMessage: String get() = section("maintenance").optString("message", "")

    /** Versions below this can't be used any more and must update. 0 = no minimum. */
    val minSupportedCode: Int get() = section("version_policy").optInt("min_supported_code", 0)

    /** Versions below this get a gentle "please update". */
    val recommendCode: Int get() = section("version_policy").optInt("recommend_code", 0)

    // ---- Servers -----------------------------------------------------------------------------

    /** LRCLIB address the developer chose (https only), else the built-in one. */
    val lrclibBase: String
        get() = section("endpoints").optString("lrclib", "").takeIf { it.startsWith("https://") }
            ?.trimEnd('/') ?: "https://lrclib.net"

    /** Map servers (https only), in order of preference, or empty for the built-in list. */
    val overpassServers: List<String>
        get() {
            val a: JSONArray = section("endpoints").optJSONArray("overpass") ?: return emptyList()
            return (0 until a.length()).map { a.optString(it) }.filter { it.startsWith("https://") }
        }

    // ---- Syncing and diagnostics -------------------------------------------------------------

    val configPollHours: Int get() = section("sync").optInt("config_poll_hours", 12).coerceIn(1, 168)
    val wifiOnly: Boolean get() = section("sync").optBoolean("wifi_only", false)

    val telemetryIntervalHours: Int get() = section("telemetry").optInt("interval_hours", 24).coerceIn(1, 168)
    val telemetryMaxBatch: Int get() = section("telemetry").optInt("max_batch", 100).coerceIn(1, 200)

    /** Which kinds of diagnostics the developer wants right now (empty = all). */
    fun telemetryKindEnabled(kind: String): Boolean {
        val a = section("telemetry").optJSONArray("enabled_kinds") ?: return true
        if (a.length() == 0) return true
        return (0 until a.length()).any { a.optString(it) == kind }
    }

    // ---- Permissions the app may ask for -----------------------------------------------------

    fun mayAsk(permission: String): Boolean = section("permissions").optBoolean(permission, true)
}
