package dev.aodlyrics

/** Parses ".lrc" synced lyrics: "[01:23.45] some line". */
object LrcParser {
    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    private val wordTag = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*\]""", RegexOption.IGNORE_CASE)

    fun parse(lrc: String): List<LyricLine> {
        val offset = offsetTag.find(lrc)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val out = mutableListOf<LyricLine>()
        for (raw in lrc.lines()) {
            val tags = timeTag.findAll(raw).toList()
            if (tags.isEmpty()) continue
            val text = raw.substring(tags.last().range.last + 1).replace(wordTag, "").trim()
            for (m in tags) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val fracMs = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                // Blank lines are kept on purpose: they mark instrumental gaps.
                out += LyricLine((min * 60_000 + sec * 1000 + fracMs - offset).coerceAtLeast(0), text)
            }
        }
        return out.sortedBy { it.timeMs }
    }

    /**
     * True for lyrics nobody could sing: 10 or more lines averaging under half a second each, like
     * a whole song squeezed into a few seconds. Even fast rap is slower. Only the time from the
     * first line to the last counts, so long intros and outros are fine; blank lines are ignored.
     */
    fun hasBrokenTiming(lines: List<LyricLine>): Boolean {
        val sung = lines.filter { it.text.isNotBlank() }
        if (sung.size < 10) return false
        return sung.last().timeMs - sung.first().timeMs < (sung.size - 1) * 500L
    }
}
