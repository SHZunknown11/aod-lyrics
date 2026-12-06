package dev.aodlyrics

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * Anonymous problem reports the developer can learn from. A report says what version, phone and
 * Android it is, the phone's language and country (so lyrics and languages can be prioritised),
 * and the app's own recent error log. It never includes GPS location, contacts, accounts, or any
 * name — nothing that identifies the person.
 *
 * Sending is the person's choice (Settings, asked once on first launch). When they've agreed,
 * a crash is reported by itself on the next launch; otherwise nothing leaves the phone until they
 * tap "Report a problem", which they can send by email or any app they pick.
 */
object Diagnostics {
    private const val TAG = "AodLyrics"
    private const val CRASH_FILE = "last-crash.txt"

    fun init(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                File(app.filesDir, CRASH_FILE).writeText(Log.getStackTraceString(e))
            }
            previous?.uncaughtException(thread, e)
        }
        // If a crash was saved last time and the person allows reports, send it now.
        if (Prefs.diagnosticsOptIn) {
            val f = File(app.filesDir, CRASH_FILE)
            if (f.exists()) {
                val crash = runCatching { f.readText() }.getOrNull()
                f.delete()
                if (!crash.isNullOrBlank()) {
                    Thread { send(app, build(app, "crash", "", crash)) }.start()
                }
            }
        }
    }

    /** Everything a report contains. Collected here so it's easy to see exactly what is sent. */
    fun build(context: Context, kind: String, note: String, crash: String? = null): JSONObject {
        val loc = Locale.getDefault()
        val version = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            "${info.versionName} ($code)"
        }.getOrDefault("?")
        return JSONObject().apply {
            put("app", "AOD Lyrics")
            put("version", version)
            put("kind", kind)                       // crash | manual
            put("install", Prefs.installId)         // random, groups one phone's reports
            put("android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("language", loc.language)           // e.g. fa, hi, pa
            put("country", loc.country)             // e.g. IR, IN  — from the phone's settings, not GPS
            put("timezone", TimeZone.getDefault().id)
            put("time", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(java.util.Date()))
            if (note.isNotBlank()) put("note", note)
            put("log", crash ?: recentLog())
        }
    }

    /** The app's own recent log lines (Android only lets an app read its own). */
    private fun recentLog(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "300"))
        p.inputStream.bufferedReader().useLines { lines ->
            lines.filter { it.contains("AodLyrics") || it.contains("AndroidRuntime") }
                .toList().takeLast(120).joinToString("\n")
        }
    }.getOrDefault("")

    /** Sends a report to the developer's endpoint. Returns true on success. */
    fun send(context: Context, report: JSONObject): Boolean {
        val url = RemoteConfig.diagnosticsUrl
        if (url.isBlank()) return false
        return runCatching {
            val res = Http.request(
                url, method = "POST", body = report.toString(),
                headers = mapOf("Content-Type" to "application/json"),
                readTimeoutMs = 10_000,
            )
            res.code in 200..299
        }.getOrElse { Log.w(TAG, "Report send failed: $it"); false }
    }
}
