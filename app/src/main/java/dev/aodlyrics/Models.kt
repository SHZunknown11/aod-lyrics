package dev.aodlyrics

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** What the music app says is playing. */
data class NowPlaying(
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val mediaId: String?,
) {
    /** Same song regardless of when the duration arrives. */
    val songId: String get() = "${title.trim().lowercase()}|${artist.trim().lowercase()}"

    /** Includes duration so a music video and the audio version get separate lyrics. */
    val cacheKey: String get() = sha1("$songId|${(durationMs + 500) / 1000}")
}

data class LyricLine(val timeMs: Long, val text: String)

data class Lyrics(
    val synced: List<LyricLine>,
    val plain: String?,
    val source: String,
    /** True when the timing was guessed from plain lyrics rather than synced by someone. */
    val estimated: Boolean = false,
) {
    val isSynced: Boolean get() = synced.isNotEmpty()

    fun toJson(): JSONObject = JSONObject()
        .put("source", source)
        .put("estimated", estimated)
        .put("plain", plain ?: JSONObject.NULL)
        .put("synced", JSONArray().apply {
            synced.forEach { put(JSONObject().put("t", it.timeMs).put("x", it.text)) }
        })

    companion object {
        fun fromJson(o: JSONObject): Lyrics {
            val arr = o.optJSONArray("synced") ?: JSONArray()
            val lines = (0 until arr.length()).map {
                val l = arr.getJSONObject(it)
                LyricLine(l.getLong("t"), l.optString("x"))
            }
            return Lyrics(lines, o.str("plain"), o.optString("source", "saved"), o.optBoolean("estimated", false))
        }
    }
}

/**
 * Guesses when each line is sung from plain lyrics: singing starts after a short intro and the
 * lines share the rest of the song in proportion to their length. Often off, so it is labelled.
 */
fun estimateTiming(plain: String, durationMs: Long): List<LyricLine> {
    val lines = plain.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("[") }
    if (lines.isEmpty() || durationMs <= 0) return emptyList()
    val start = (durationMs * 0.08).toLong().coerceIn(5_000L, 25_000L)
    val end = (durationMs * 0.94).toLong()
    val weights = lines.map { maxOf(it.length, 8).toDouble() }
    val total = weights.sum()
    var t = start.toDouble()
    return lines.mapIndexed { i, line ->
        LyricLine(t.toLong(), line).also { t += (end - start) * weights[i] / total }
    }
}

fun sha1(s: String): String =
    MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

/** Returns the string, or null if the key is missing, JSON null or blank. */
fun JSONObject.str(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
