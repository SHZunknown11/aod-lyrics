package dev.aodlyrics

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import org.json.JSONObject

/** Which of the app's permissions are granted right now. Used by Settings and diagnostics. */
object Permissions {
    fun notifications(c: Context) = Build.VERSION.SDK_INT < 33 ||
        c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun notificationAccess(c: Context): Boolean {
        val me = ComponentName(c, LyricsListenerService::class.java)
        if (Build.VERSION.SDK_INT >= 27) {
            return c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(me)
        }
        val list = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun fullScreen(c: Context) =
        Build.VERSION.SDK_INT < 34 || c.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    fun batteryExempt(c: Context) =
        c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

    fun maps(c: Context) =
        c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Granted / not granted only — never anything the permission gives access to. */
    fun snapshot(c: Context): JSONObject = JSONObject().apply {
        put("notifications", notifications(c))
        put("notification_access", notificationAccess(c))
        put("full_screen", fullScreen(c))
        put("battery_exempt", batteryExempt(c))
        put("maps_permission", maps(c))
    }
}
