package dev.aodlyrics

/**
 * Text helpers for matching song titles across scripts, with Persian in mind.
 * Persian titles show up as Persian script ("پرنده"), as Latin "Finglish" ("Parandeh"),
 * or both; Arabic-keyboard letters (ي, ك) and half-spaces make identical words look different.
 */
object TextMatch {

    fun isRtl(s: String): Boolean = s.any {
        val d = Character.getDirectionality(it)
        d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }

    /** True when most lyric lines are right-to-left (Persian, Arabic, Urdu...). */
    fun mostlyRtl(lines: List<String>): Boolean {
        val textLines = lines.filter { it.isNotBlank() }
        if (textLines.isEmpty()) return false
        return textLines.count { isRtl(it) } * 2 > textLines.size
    }

    private val diacritics = Regex("[\\u064B-\\u065F\\u0670\\u0640]") // harakat, superscript alef, tatweel
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    /** Lowercase, unify Arabic/Persian letter forms and digits, strip marks and punctuation. */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s.lowercase()) {
            sb.append(
                when (c) {
                    'ي', 'ى', 'ئ' -> 'ی'
                    'ك' -> 'ک'
                    'ة', 'ۀ' -> 'ه'
                    'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                    'ؤ' -> 'و'
                    '‌', '‍' -> ' ' // half-space
                    in '۰'..'۹' -> '0' + (c - '۰')
                    in '٠'..'٩' -> '0' + (c - '٠')
                    else -> c
                }
            )
        }
        return sb.toString().replace(diacritics, "").replace(nonWord, " ").trim()
    }

    private val finglish = mapOf(
        'ا' to "a", 'ب' to "b", 'پ' to "p", 'ت' to "t", 'ث' to "s", 'ج' to "j", 'چ' to "ch",
        'ح' to "h", 'خ' to "kh", 'د' to "d", 'ذ' to "z", 'ر' to "r", 'ز' to "z", 'ژ' to "zh",
        'س' to "s", 'ش' to "sh", 'ص' to "s", 'ض' to "z", 'ط' to "t", 'ظ' to "z", 'ع' to "",
        'غ' to "gh", 'ف' to "f", 'ق' to "gh", 'ک' to "k", 'گ' to "g", 'ل' to "l", 'م' to "m",
        'ن' to "n", 'ء' to "",
    )

    /** Rough Persian-script → Latin spelling, only used as an extra search query. */
    fun toFinglish(s: String): String {
        val n = normalize(s)
        val sb = StringBuilder()
        var wordStart = true
        for ((i, c) in n.withIndex()) {
            val atEnd = i == n.lastIndex || n[i + 1] == ' '
            val latin = when (c) {
                'و' -> if (wordStart) "v" else "o"
                'ه' -> if (atEnd && !wordStart) "eh" else "h"
                'ی' -> if (wordStart) "y" else "i"
                else -> finglish[c] ?: c.toString()
            }
            sb.append(latin)
            wordStart = c == ' '
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** 0..1: how much two titles agree (word overlap, or one containing the other). */
    fun similarity(a: String, b: String): Float {
        val x = normalize(a)
        val y = normalize(b)
        if (x.isEmpty() || y.isEmpty()) return 0f
        if (x == y) return 1f
        if (x.contains(y) || y.contains(x)) return 0.85f
        val wx = x.split(' ').filter { it.length > 1 }.toSet()
        val wy = y.split(' ').filter { it.length > 1 }.toSet()
        if (wx.isEmpty() || wy.isEmpty()) return 0f
        val common = wx.intersect(wy).size.toFloat()
        return common / minOf(wx.size, wy.size)
    }
}
