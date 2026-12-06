package dev.aodlyrics

import android.content.Context
import android.os.Build

/**
 * Tells the app when the developer has published a newer version. The newest version number comes
 * from [RemoteConfig] (which the developer sets when they publish a release); if it's higher than
 * what's installed, the app offers to open the download so the person can install it. The person
 * always taps Install themselves — the app never updates its own code silently.
 */
object UpdateChecker {
    class Update(val versionName: String, val note: String, val apkUrl: String, val versionCode: Int)

    fun installedCode(context: Context): Int = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
    }.getOrDefault(0)

    /** A newer version to offer, or null. Skips a version the person chose to skip. */
    fun available(context: Context): Update? {
        val latest = RemoteConfig.latestVersionCode
        if (latest <= installedCode(context) || latest <= Prefs.skippedVersionCode) return null
        return Update(
            RemoteConfig.latestVersionName.ifBlank { "new version" },
            RemoteConfig.updateNote,
            RemoteConfig.apkUrl,
            latest,
        )
    }
}
