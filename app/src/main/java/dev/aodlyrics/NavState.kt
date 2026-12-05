package dev.aodlyrics

/** Turn-by-turn directions read from Google Maps' navigation notification. */
object NavState {
    const val MAPS = "com.google.android.apps.maps"

    @Volatile var active = false
    @Volatile var title = ""   // e.g. "200 m"
    @Volatile var text = ""    // e.g. "Turn left onto Landran Rd"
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
    }
}
