package dev.aodlyrics

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.util.Locale

/**
 * The crash catcher, and a readable problem report the person can share themselves.
 *
 * A crash is saved to a file (only if the person agreed to diagnostics) and sent by the sync job
 * the next time there's a network. Nothing here includes location, contacts, accounts, song
 * names or anything else that identifies the person; see [Redact].
 */
object Diagnostics {
    fun init(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                Telemetry.saveCrash(e)
                SyncJob.soon(app)
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** A plain report the person can read and send by email or any app they choose. */
    fun build(context: Context, note: String): JSONObject = Api.deviceInfo(context).apply {
        put("app", "AOD Lyrics")
        put("install", Prefs.installId)
        put("language", Locale.getDefault().language)
        put("android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        if (note.isNotBlank()) put("note", Redact.text(note))
        put("log", Redact.text(recentLog()))
    }

    /** The app's own recent log lines (Android only lets an app read its own). */
    fun recentLog(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "300"))
        p.inputStream.bufferedReader().useLines { lines ->
            lines.filter { it.contains("AodLyrics") || it.contains("AndroidRuntime") }
                .toList().takeLast(120).joinToString("\n")
        }
    }.getOrElse { Log.w("AodLyrics", "Log read failed: $it"); "" }
}
