package dev.aodlyrics

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Diagnostics, only with the person's agreement (Terms & Privacy screen, or Settings later).
 *
 * Events are written to a small file on the phone first, so nothing is lost offline; the sync job
 * ([SyncJob]) sends them in batches when there's a network, and deletes them once the server has
 * them. The buffer is capped, oldest dropped first. Everything is cleaned before it's even
 * written: no location, no song or account names, no emails, phone numbers or long numbers.
 * The server checks consent again and cleans again before storing.
 */
object Telemetry {
    private const val TAG = "AodLyrics"
    private const val BUFFER = "telemetry-buffer.jsonl"
    private const val CRASH_DIR = "crash-reports"
    private const val MAX_EVENTS = 500
    private const val MAX_CRASHES = 10

    private lateinit var app: Context
    private val lock = Any()

    fun init(context: Context) {
        app = context.applicationContext
    }

    private val iso: SimpleDateFormat
        get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    /** Records one diagnostics event, if the person agreed and the developer wants that kind. */
    fun track(kind: String, payload: JSONObject = JSONObject()) {
        if (!::app.isInitialized || !Prefs.diagnosticsOptIn) return
        if (!RemoteConfig.telemetryKindEnabled(kind)) return
        val ev = JSONObject().apply {
            put("at", iso.format(Date()))
            put("kind", kind)
            put("app_version", Api.versionName(app))
            put("payload", Redact.json(payload))
        }
        synchronized(lock) {
            runCatching {
                val f = File(app.filesDir, BUFFER)
                f.appendText(ev.toString() + "\n")
                // Keep the buffer small: drop the oldest events past the cap.
                if (f.length() > 256 * 1024) trim(f)
            }
        }
    }

    private fun trim(f: File) {
        val lines = f.readLines().filter { it.isNotBlank() }
        if (lines.size > MAX_EVENTS) f.writeText(lines.takeLast(MAX_EVENTS).joinToString("\n", postfix = "\n"))
    }

    /** Sends buffered events in batches. Called by the sync job only. */
    fun flush(): Boolean {
        if (!Prefs.diagnosticsOptIn) {
            clear(); return true
        }
        val max = RemoteConfig.telemetryMaxBatch
        while (true) {
            val batch: List<String> = synchronized(lock) {
                val f = File(app.filesDir, BUFFER)
                if (!f.exists()) return true
                f.readLines().filter { it.isNotBlank() }.take(max)
            }
            if (batch.isEmpty()) return true
            val events = batch.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            if (events.isNotEmpty() && !Api.sendTelemetry(events)) return false
            synchronized(lock) {
                val f = File(app.filesDir, BUFFER)
                val rest = f.readLines().filter { it.isNotBlank() }.drop(batch.size)
                if (rest.isEmpty()) f.delete() else f.writeText(rest.joinToString("\n", postfix = "\n"))
            }
        }
    }

    fun clear() = synchronized(lock) { File(app.filesDir, BUFFER).delete(); Unit }

    fun pendingCount(): Int = synchronized(lock) {
        runCatching { File(app.filesDir, BUFFER).readLines().count { it.isNotBlank() } }.getOrDefault(0)
    }

    // ---- Crashes -----------------------------------------------------------------------------

    /**
     * Saves a crash report to send later. Called from the crash catcher, so it only writes a file
     * (the app is about to close). Crash reports are part of diagnostics, so they need consent.
     */
    fun saveCrash(e: Throwable, kind: String = "crash") {
        if (!::app.isInitialized || !Prefs.diagnosticsOptIn) return
        runCatching {
            val dir = File(app.filesDir, CRASH_DIR).apply { mkdirs() }
            val report = Api.deviceInfo(app).apply {
                put("at", iso.format(Date()))
                put("kind", kind)
                put("message", Redact.text("${e.javaClass.name}: ${e.message ?: ""}").take(2000))
                put("stacktrace", Redact.text(Log.getStackTraceString(e)).take(16_000))
            }
            File(dir, "crash-${System.currentTimeMillis()}.json").writeText(report.toString())
            dir.listFiles()?.sortedBy { it.name }?.dropLast(MAX_CRASHES)?.forEach { it.delete() }
        }
    }

    /** A problem the person reports by hand, with an optional note. */
    fun saveManualReport(note: String) {
        if (!::app.isInitialized) return
        runCatching {
            val dir = File(app.filesDir, CRASH_DIR).apply { mkdirs() }
            val report = Api.deviceInfo(app).apply {
                put("at", iso.format(Date()))
                put("kind", "manual")
                put("message", Redact.text(note).take(2000).ifBlank { "Reported from Settings" })
                put("stacktrace", Redact.text(Diagnostics.recentLog()).take(16_000))
            }
            File(dir, "manual-${System.currentTimeMillis()}.json").writeText(report.toString())
        }
    }

    fun flushCrashes(): Boolean {
        val dir = File(app.filesDir, CRASH_DIR)
        val files = dir.listFiles()?.sortedBy { it.name } ?: return true
        for (f in files) {
            val manual = f.name.startsWith("manual-")
            if (!manual && !Prefs.diagnosticsOptIn) { f.delete(); continue }
            val report = runCatching { JSONObject(f.readText()) }.getOrNull()
            if (report == null) { f.delete(); continue }
            if (!Api.sendCrash(report)) return false
            f.delete()
        }
        return true
    }

    fun hasCrashes(): Boolean = File(app.filesDir, CRASH_DIR).listFiles()?.isNotEmpty() == true

    // ---- Regular check-ins -------------------------------------------------------------------

    /** Once a day at most: which features are on and which permissions are granted. No content. */
    fun dailyReport(context: Context) {
        val now = System.currentTimeMillis()
        if (now - Prefs.lastDeviceReport < RemoteConfig.telemetryIntervalHours * 3_600_000L) return
        Prefs.lastDeviceReport = now
        track("device", JSONObject().apply {
            put("sdk", Build.VERSION.SDK_INT)
            put("brand", Build.BRAND)
            put("network", Api.networkType(context))
        })
        track("usage", JSONObject().apply {
            put("display_mode", Prefs.displayMode)
            put("page_mode", Prefs.showWhen)
            put("aod_line", Prefs.aodLine)
            put("nav_on_aod", Prefs.navOnAod)
            put("yt_fallback", Prefs.ytFallback)
            put("estimate_timing", Prefs.estimateTiming)
            put("text_size", Prefs.aodTextSize)
            put("config_version", Prefs.configVersion)
        })
        track("permissions", Permissions.snapshot(context))
    }
}

/** Removes anything personal from text and data before it can leave the phone. */
object Redact {
    private val keys = Regex("pass|secret|token|email|phone|imei|serial|mac|ssn|lat|lon|location|title|artist|song|account|name", RegexOption.IGNORE_CASE)
    private val email = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
    private val coords = Regex("-?\\d{1,3}\\.\\d{3,},\\s*-?\\d{1,3}\\.\\d{3,}")
    private val longNumber = Regex("\\+?\\d[\\d -]{6,}\\d")
    private val uri = Regex("content://\\S+|file://\\S+|/storage/emulated/\\S+")

    fun text(s: String): String = s
        .replace(email, "[email]")
        .replace(coords, "[location]")
        .replace(uri, "[path]")
        .replace(longNumber, "[number]")

    fun json(o: JSONObject): JSONObject {
        val out = JSONObject()
        for (k in o.keys()) {
            val v = o.opt(k)
            out.put(k, when {
                keys.containsMatchIn(k) && k != "display_mode" && k != "page_mode" -> "[redacted]"
                v is JSONObject -> json(v)
                v is String -> text(v).take(500)
                else -> v
            })
        }
        return out
    }
}
