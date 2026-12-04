package dev.aodlyrics

/**
 * YouTube Music often reports video-style titles such as
 *   "Artist - Song (Official Video) | Movie"  by channel "T-Series".
 * This turns them into a clean song title + artist for the lyrics search.
 */
object TitleCleaner {

    private val bracketJunk = Regex(
        """\s*[(\[][^)\]]*(?:\b(?:official|video|audio|lyrics?|lyrical|visuali[sz]er|full song|hd|4k|remaster(?:ed)?|music video|explicit|from)\b|موزیک|ویدیو|ویدئو|متن|رسمی|آهنگ|لایو|اجرای زنده)[^)\]]*[)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val featPart = Regex(
        """\s*[(\[]?\s*\b(feat\.?|ft\.?|featuring)\s[^)\]]*[)\]]?""",
        RegexOption.IGNORE_CASE
    )
    private val topicSuffix = Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE)
    private val vevoSuffix = Regex("""VEVO$""", RegexOption.IGNORE_CASE)
    private val dash = Regex("""\s[-–—]\s""")
    private val artistSplit = Regex("""\s*(,|&|\sx\s|\sfeat\.?\s|\sft\.?\s)\s*""", RegexOption.IGNORE_CASE)

    /** Record-label channels that upload songs under their own name. */
    private val labels = setOf(
        "t-series", "sony music india", "zee music company", "saregama music", "tips official",
        "speed records", "yrf", "white hill music", "desi melodies", "geet mp3", "times music",
        "t-series apna punjab", "jass records", "brown town music", "humble music", "amara muzik",
        "sony music", "warner music india", "universal music india", "tips music", "venus"
    )

    fun clean(title: String, artist: String): Pair<String, String> {
        var t = title.trim()
        var a = artist.replace(topicSuffix, "").replace(vevoSuffix, "").trim()

        t = t.replace(bracketJunk, "")
        // "Googoosh - Parandeh | گوگوش - پرنده": keep the first version of the title.
        for (sep in listOf(" | ", " ｜ ", " // ")) if (t.contains(sep)) t = t.substringBefore(sep)

        dash.find(t)?.let { m ->
            val left = t.substring(0, m.range.first).trim()
            val right = t.substring(m.range.last + 1).trim()
            val aLow = a.lowercase()
            val leftLow = left.lowercase()
            val rightLow = right.lowercase()
            if (a.isEmpty() || aLow in labels || leftLow.contains(aLow) || aLow.contains(leftLow)) {
                // "Artist - Song"
                a = left
                t = right
            } else if (rightLow.contains(aLow) || aLow.contains(rightLow)) {
                // "Song - Artist"
                t = left
            }
        }

        t = t.replace(featPart, "").replace(bracketJunk, "").trim().trim('"', '\'', '“', '”').trim()
        return t.ifBlank { title.trim() } to a
    }

    fun primaryArtist(artist: String): String =
        artist.split(artistSplit).firstOrNull()?.trim().orEmpty()
}
