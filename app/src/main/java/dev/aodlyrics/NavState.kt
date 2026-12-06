package dev.aodlyrics

/** Turn-by-turn directions read from Google Maps' navigation notification. */
object NavState {
    const val MAPS = "com.google.android.apps.maps"

    @Volatile var active = false
    @Volatile var title = ""   // e.g. "200 m"
    @Volatile var text = ""    // e.g. "Turn left onto Landran Rd"
    /** Google Maps' turn arrow for the next step (white on transparent once drawn). */
    @Volatile var arrow: android.graphics.Bitmap? = null
    /** e.g. "Arrive 4:35 PM". */
    @Volatile var eta = ""
    /** Metres left on the route, when Maps reports progress; -1 if unknown. */
    @Volatile var remainingM = -1

    /** Metres to the next turn from a title like "350 m" or "1.2 km"; -1 if the title has none. */
    fun turnDistanceM(): Float {
        val m = DIST.find(title.trim()) ?: return -1f
        val v = m.groupValues[1].replace(',', '.').toFloatOrNull() ?: return -1f
        return when (m.groupValues[2].lowercase()) {
            "km" -> v * 1000f
            "mi" -> v * 1609f
            "ft" -> v * 0.3048f
            else -> v
        }
    }

    private val DIST = Regex("^(\\d+(?:[.,]\\d+)?)\\s*(km|m|mi|ft)\\b", RegexOption.IGNORE_CASE)

    /** Direction of the next step in degrees: -90 left, +90 right, +-45 slight, 0 straight; NaN if unknown. */
    fun turnAngle(): Float {
        val t = "$title $text".lowercase()
        val side = when {
            Regex("\\bleft\\b").containsMatchIn(t) -> -1f
            Regex("\\bright\\b").containsMatchIn(t) -> 1f
            else -> 0f
        }
        return when {
            side == 0f && Regex("\\b(continue|straight|head|keep)\\b").containsMatchIn(t) -> 0f
            side == 0f -> Float.NaN
            Regex("\\b(slight|keep|bear|fork|exit|ramp)\\b").containsMatchIn(t) -> 40f * side
            Regex("\\bsharp\\b").containsMatchIn(t) -> 135f * side
            Regex("u-?turn").containsMatchIn(t) -> 150f * side
            else -> 90f * side
        }
    }

    /** The street the next step is on or turns onto, e.g. "Landran Rd" from "Turn left onto Landran Rd". */
    fun street(): String {
        val all = "$title $text"
        return STREET.find(all)?.groupValues?.get(1)?.trim()?.trimEnd('.', ',').orEmpty()
    }

    private val STREET = Regex("(?i)\\b(?:onto|on|toward|towards|into|via)\\s+(.+?)(?:\\s+(?:toward|towards|then)\\b.*)?$")
    /** Turned on for this trip only, from the "Show" button. */
    @Volatile var tripEnabled = false
    @Volatile var promptedThisTrip = false
    var key: String? = null

    fun shown() = active && (Prefs.navOnAod || tripEnabled)

    fun end() {
        active = false
        tripEnabled = false
        promptedThisTrip = false
        key = null
        title = ""
        text = ""
        arrow = null
        eta = ""
        remainingM = -1
    }
}
