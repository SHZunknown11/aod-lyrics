package dev.aodlyrics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import org.json.JSONObject

/**
 * Turns the phone's own always-on display off while music is playing, so it can't cover or fight
 * with the lyrics page, and puts it back exactly as it was when the music stops.
 *
 * Changing a system display setting needs WRITE_SECURE_SETTINGS. Android never offers that to apps
 * in a pop-up; it's granted once over USB:
 *   adb shell pm grant dev.aodlyrics android.permission.WRITE_SECURE_SETTINGS
 * Without the grant this does nothing and the app works as before.
 *
 * The original values are saved before anything changes, so they're restored even if the app is
 * closed or restarted in the middle of a song.
 */
object SystemAod {
    private const val TAG = "AodLyrics"
    /** Wait this long after the music stops before turning AOD back on (pauses, song changes). */
    private const val RESTORE_DELAY_MS = 30_000L

    /**
     * Where phones keep their AOD switch: (table, key). Only keys that exist on this phone and are
     * on ("1") are touched. AOSP/Pixel use doze_always_on; ColorOS uses Setting_AodEnable and Setting_AodSwitchEnable.
     */
    private val KEYS = listOf(
        "secure" to "doze_always_on",
        "secure" to "Setting_AodEnable",        // ColorOS / OPPO / OnePlus / realme
        "secure" to "Setting_AodSwitchEnable",  // ColorOS
        "system" to "aod_mode",
        "system" to "aod_show_state",
    )

    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null

    fun canControl(c: Context) =
        c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun read(c: Context, table: String, key: String): String? = runCatching {
        if (table == "system") Settings.System.getString(c.contentResolver, key)
        else Settings.Secure.getString(c.contentResolver, key)
    }.getOrNull()

    private fun write(c: Context, table: String, key: String, value: String): Boolean = runCatching {
        if (table == "system") Settings.System.putString(c.contentResolver, key, value)
        else Settings.Secure.putString(c.contentResolver, key, value)
    }.getOrElse { Log.w(TAG, "AOD: can't set $table/$key: $it"); false }

    /** Called whenever playback changes. Playing → AOD off now; stopped → back on after a pause. */
    fun onPlayback(c: Context, playing: Boolean) {
        app = c.applicationContext
        handler.removeCallbacks(restoreRunnable)
        if (playing) disable(c.applicationContext)
        else if (Prefs.aodSaved.isNotBlank()) handler.postDelayed(restoreRunnable, RESTORE_DELAY_MS)
    }

    private val restoreRunnable = Runnable { app?.let { restore(it) } }

    private fun disable(c: Context) {
        // The AOD lyric line lives in the phone's AOD, so leave AOD alone when that's in use.
        if (!Prefs.aodOffWhilePlaying || Prefs.aodLine || !canControl(c)) return
        if (Prefs.aodSaved.isNotBlank()) return // already off, original values safely saved
        val saved = JSONObject()
        for ((table, key) in KEYS) {
            val v = read(c, table, key) ?: continue
            if (v != "0") saved.put("$table/$key", v)
        }
        if (saved.length() == 0) return
        Prefs.aodSaved = saved.toString() // save first, so a crash can't lose the original setting
        for (k in saved.keys()) {
            val (table, key) = k.split('/', limit = 2)
            write(c, table, key, "0")
        }
        Log.i(TAG, "AOD off while music plays (${saved.keys().asSequence().joinToString()})")
    }

    /** Puts the phone's AOD setting back to what it was. Safe to call any time. */
    fun restore(c: Context) {
        handler.removeCallbacks(restoreRunnable)
        val saved = Prefs.aodSaved.takeIf { it.isNotBlank() } ?: return
        val o = runCatching { JSONObject(saved) }.getOrNull()
        if (o != null && canControl(c)) {
            for (k in o.keys()) {
                val (table, key) = k.split('/', limit = 2)
                write(c, table, key, o.optString(k, "1"))
            }
            Log.i(TAG, "AOD restored")
        }
        Prefs.aodSaved = ""
    }
}
