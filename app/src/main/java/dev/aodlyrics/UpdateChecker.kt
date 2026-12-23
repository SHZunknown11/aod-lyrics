package dev.aodlyrics

import android.content.Context
import android.os.Build
import org.json.JSONObject

/**
 * Tells the app when the developer has released a newer version for this phone. The server
 * decides (staged rollouts reach a growing share of phones, and a release can be pulled back), and
 * the developer can mark a version as required. The app then offers the download; Android's own
 * installer checks the new APK is signed with the same key as the installed one, and the person
 * always taps Install themselves — the app never replaces its own code silently.
 */
object UpdateChecker {
    class Update(val versionName: String, val apkUrl: String, val versionCode: Int, val mandatory: Boolean)

    fun installedCode(context: Context): Int = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
    }.getOrDefault(0)

    /** True when this version is below the minimum the developer still supports. */
    fun belowMinimum(context: Context): Boolean {
        val min = maxOf(RemoteConfig.minSupportedCode, pending()?.optInt("min_supported_code") ?: 0)
        return min > 0 && installedCode(context) < min
    }

    private fun pending(): JSONObject? = Prefs.pendingUpdate.takeIf { it.isNotBlank() }
        ?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** A newer version to offer, or null. A skipped version isn't offered again unless required. */
    fun available(context: Context): Update? {
        if (BuildConfig.PLAY) return null   // the Play Store updates it
        val p = pending() ?: return null
        val code = p.optInt("latest_code")
        val mandatory = p.optBoolean("mandatory") || belowMinimum(context)
        if (code <= installedCode(context)) return null
        if (!mandatory && code <= Prefs.skippedVersionCode) return null
        val url = p.optString("apk_url").takeIf { it.startsWith("https://") } ?: return null
        return Update(p.optString("latest_version", "new version"), url, code, mandatory)
    }
}
