package dev.aodlyrics

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Back up and restore everything the app keeps: settings, saved lyrics (including ones you
 * synced yourself) and saved map areas, as one .zip file. Used from Settings (any file you pick)
 * and over USB (a file in the app's own folder on shared storage).
 */
object Backup {
    private const val PREFS = "aod_lyrics"
    private val FOLDERS = listOf("lyrics", "roads")

    /** The file used over USB: /sdcard/Android/data/dev.aodlyrics/files/aodlyrics-backup.zip */
    fun usbFile(context: Context) = File(context.getExternalFilesDir(null), "aodlyrics-backup.zip")

    /** Writes the backup; returns how many files went in (settings count as one). */
    fun export(context: Context, out: OutputStream): Int {
        var count = 0
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("settings.json"))
            zip.write(settingsJson(context).toString(2).toByteArray())
            zip.closeEntry()
            count++
            for (folder in FOLDERS) {
                File(context.filesDir, folder).listFiles()?.filter { it.isFile }?.forEach { f ->
                    zip.putNextEntry(ZipEntry("$folder/${f.name}"))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    count++
                }
            }
        }
        return count
    }

    /** Restores a backup over what's there now; returns how many files came back. */
    fun import(context: Context, input: InputStream): Int {
        var count = 0
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name
                when {
                    name == "settings.json" -> {
                        restoreSettings(context, JSONObject(zip.readBytes().toString(Charsets.UTF_8)))
                        count++
                    }
                    // Only plain files inside the known folders: nothing can be written elsewhere.
                    name.substringBefore('/') in FOLDERS && name.count { it == '/' } == 1 &&
                        !name.contains("..") && name.endsWith(".json") -> {
                        val dir = File(context.filesDir, name.substringBefore('/')).apply { mkdirs() }
                        File(dir, name.substringAfter('/')).outputStream().use { zip.copyTo(it) }
                        count++
                    }
                }
                zip.closeEntry()
            }
        }
        return count
    }

    /**
     * Belongs to this install only, so never copied to or from a backup: a restored phone gets
     * its own install number and registers by itself. Settings, consent and choices are kept.
     */
    private val PER_INSTALL = setOf(
        "install_id", "device_token", "registered_code", "registered_at", "location_at", "pending_location", "aod_saved", "api_base", "verified_config", "config_version",
        "config_fetched", "device_reported", "pending_update", "consent_dirty",
    )

    private fun settingsJson(context: Context): JSONObject {
        val all = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
        val o = JSONObject()
        for ((k, v) in all) {
            if (k in PER_INSTALL) continue
            val typed = JSONObject()
            when (v) {
                is Boolean -> typed.put("b", v)
                is Int -> typed.put("i", v)
                is Long -> typed.put("l", v)
                is Float -> typed.put("f", v.toDouble())
                is String -> typed.put("s", v)
                is Set<*> -> typed.put("set", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            o.put(k, typed)
        }
        return o
    }

    private fun restoreSettings(context: Context, o: JSONObject) {
        val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        for (k in o.keys()) {
            if (k in PER_INSTALL) continue
            val t = o.getJSONObject(k)
            when {
                t.has("b") -> ed.putBoolean(k, t.getBoolean("b"))
                t.has("i") -> ed.putInt(k, t.getInt("i"))
                t.has("l") -> ed.putLong(k, t.getLong("l"))
                t.has("f") -> ed.putFloat(k, t.getDouble("f").toFloat())
                t.has("s") -> ed.putString(k, t.getString("s"))
                t.has("set") -> {
                    val a = t.getJSONArray("set")
                    ed.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet())
                }
            }
        }
        ed.putBoolean("consent_dirty", true)   // tell the server about the restored choices
        ed.commit()
    }
}
