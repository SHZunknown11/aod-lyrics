package dev.aodlyrics

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.util.Log
import org.json.JSONObject
import java.util.Locale
import java.util.TimeZone

/**
 * Talks to the developer's server (a Cloudflare Worker). HTTPS only. Every call after the first
 * carries this install's device token, which the server made when the install registered; it's
 * the random install id plus the server's signature over it, nothing about the person.
 *
 * Calls run on background threads (the sync job) and never throw: a failure returns null and the
 * job tries again later.
 */
object Api {
    private const val TAG = "AodLyrics"

    /** The server address built into this version. Empty = no server yet (everything stays local). */
    const val DEFAULT_BASE = "https://aodlyrics-backend.mochi-kitchen.workers.dev"

    val base: String
        get() = Prefs.apiBaseOverride.takeIf { it.startsWith("https://") }?.trimEnd('/') ?: DEFAULT_BASE

    val enabled: Boolean get() = base.startsWith("https://")

    fun versionCode(context: Context): Int = UpdateChecker.installedCode(context)

    fun versionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    private fun call(path: String, method: String = "GET", body: JSONObject? = null, auth: Boolean = true): JSONObject? {
        if (!enabled) return null
        return runCatching {
            val headers = mutableMapOf("Content-Type" to "application/json", "Accept" to "application/json")
            if (auth) headers["Authorization"] = "Bearer " + Prefs.deviceToken
            val res = Http.request(base + path, method, body?.toString(), headers, readTimeoutMs = 15_000)
            if (res.code == 401 && auth) {
                // The server no longer knows this token (e.g. its secret was rotated): register again.
                Prefs.deviceToken = ""
                return null
            }
            if (res.code !in 200..299) {
                Log.w(TAG, "Server $method $path -> ${res.code}")
                return null
            }
            JSONObject(res.body)
        }.getOrElse { Log.w(TAG, "Server $method $path failed: $it"); null }
    }

    /** Registers (or refreshes) this install. Needed once per install and once per app update. */
    fun ensureRegistered(context: Context): Boolean {
        val code = versionCode(context)
        // Refresh the device details once a day too (network, battery, storage change).
        val fresh = System.currentTimeMillis() - Prefs.registeredAt < 24 * 3_600_000L
        if (Prefs.deviceToken.isNotBlank() && Prefs.registeredCode == code && fresh) return true
        val res = call("/v1/register", "POST", deviceInfo(context).apply {
            put("extra", deviceExtra(context))
            put("install_id", Prefs.installId)
            put("consent_version", Prefs.consentVersion)
            put("consent_diagnostics", Prefs.diagnosticsOptIn)
            put("consent_location", hasLocation(context))
            put("consent_account", false)
        }, auth = false) ?: return false
        val token = res.optString("device_token")
        if (token.isBlank()) return false
        Prefs.deviceToken = token
        Prefs.registeredCode = code
        Prefs.registeredAt = System.currentTimeMillis()
        Prefs.consentDirty = false   // register carried the current consent too
        return true
    }

    /** Downloads the signed settings and applies them if the signature checks out. */
    fun refreshConfig(): Boolean {
        val res = call("/v1/config") ?: return false
        if (res.isNull("config")) return true    // nothing published yet: ask again next sync
        val version = res.optInt("version")
        // Already have it, or a newer good one arrived: done until the next poll.
        val ok = version <= Prefs.configVersion ||
            RemoteConfig.accept(version, res.optString("config"), res.optString("signature"))
        if (ok) Prefs.lastConfigFetch = System.currentTimeMillis()
        return ok
    }

    /** Asks whether a newer version is meant for this phone (staged rollouts decide per install). */
    fun checkUpdate(context: Context): JSONObject? {
        val res = call("/v1/update?code=" + versionCode(context)) ?: return null
        Prefs.pendingUpdate = if (res.optBoolean("update_available") || res.optBoolean("mandatory")) res.toString() else ""
        return res
    }

    fun sendConsent(context: Context): Boolean {
        val res = call("/v1/consent", "POST", JSONObject().apply {
            put("consent_version", Prefs.consentVersion)
            put("diagnostics", Prefs.diagnosticsOptIn)
            put("location", !BuildConfig.PLAY && hasLocation(context))
            put("account", false)
        }) ?: return false
        if (res.optBoolean("ok")) Prefs.consentDirty = false
        return res.optBoolean("ok")
    }

    /** Sends the latest precise location fix (taken only while the app is open, with permission). */
    fun sendLocation(fix: JSONObject): Boolean =
        call("/v1/location", "POST", fix)?.optBoolean("ok") == true

    fun sendTelemetry(events: List<JSONObject>): Boolean =
        call("/v1/telemetry", "POST", JSONObject().put("events", org.json.JSONArray(events)))?.optBoolean("ok") == true

    fun sendCrash(report: JSONObject): Boolean =
        call("/v1/crash", "POST", report)?.optBoolean("ok") == true

    /**
     * Files a request for the developer to delete what the server holds about this install. The app
     * can't delete anything itself; the developer approves the request from the dashboard.
     */
    fun requestDeletion(): Boolean = call("/v1/forget", "POST", JSONObject())?.optBoolean("ok") == true

    /** The non-identifying facts about this phone that registration and reports carry. */
    fun deviceInfo(context: Context): JSONObject = JSONObject().apply {
        put("app_version", versionName(context))
        put("app_version_code", versionCode(context))
        put("os_version", Build.VERSION.RELEASE)
        put("sdk_int", Build.VERSION.SDK_INT)
        put("kernel_version", System.getProperty("os.version") ?: "")
        put("manufacturer", Build.MANUFACTURER)
        put("model", Build.MODEL)
        put("arch", Build.SUPPORTED_ABIS.firstOrNull() ?: "")
        put("timezone", TimeZone.getDefault().id)
        put("locale", Locale.getDefault().toLanguageTag())
        put("network_type", networkType(context))
        put("battery_optimized", !runCatching {
            context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false))
    }

    /** More about the phone, for the developer's install list (disclosed in the terms). */
    fun deviceExtra(context: Context): JSONObject = JSONObject().apply {
        put("store", if (BuildConfig.PLAY) "play" else "github")
        put("build", Build.DISPLAY)
        put("brand", Build.BRAND)
        put("device", Build.DEVICE)
        put("hardware", Build.HARDWARE)
        put("board", Build.BOARD)
        if (Build.VERSION.SDK_INT >= 31) put("soc", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        put("security_patch", Build.VERSION.SECURITY_PATCH)
        put("cpu_cores", Runtime.getRuntime().availableProcessors())
        runCatching {
            val mi = android.app.ActivityManager.MemoryInfo()
            context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(mi)
            put("ram_total_mb", mi.totalMem / 1_048_576)
            put("ram_free_mb", mi.availMem / 1_048_576)
        }
        runCatching {
            val st = android.os.StatFs(context.filesDir.absolutePath)
            put("storage_total_gb", st.totalBytes / 1_073_741_824)
            put("storage_free_gb", st.availableBytes / 1_073_741_824)
        }
        runCatching {
            val dm = context.resources.displayMetrics
            put("screen", "${dm.widthPixels}x${dm.heightPixels} @ ${dm.densityDpi}dpi")
        }
        runCatching {
            val bm = context.getSystemService(android.os.BatteryManager::class.java)
            put("battery_percent", bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY))
            put("charging", bm.isCharging)
        }
        runCatching {
            val tm = context.getSystemService(android.telephony.TelephonyManager::class.java)
            put("carrier", tm.networkOperatorName)
            put("sim_country", tm.simCountryIso)
        }
        put("uptime_hours", android.os.SystemClock.elapsedRealtime() / 3_600_000)
        put("permissions", Permissions.snapshot(context))
    }

    fun networkType(context: Context): String = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "none"
        when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
    }.getOrDefault("unknown")

    private fun hasLocation(context: Context) =
        context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
}
