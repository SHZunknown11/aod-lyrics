package dev.aodlyrics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The phone's current position from its own sensors (satellite, Wi-Fi and cell), the Android
 * equivalent of the browser's getCurrentPosition with enableHighAccuracy and maximumAge 0.
 *
 * Only with the location permission the person granted, only while the app is open on screen
 * (it is never fetched in the background), and at most once an hour. Disclosed in the terms.
 */
object PreciseLocation {
    private const val TAG = "AodLyrics"
    // How often a fresh fix is taken, at most. A new position is taken no more often than this, to
    // spare the battery and GPS, and only while an app screen is on (so no background-location
    // permission is needed).
    private const val MIN_INTERVAL_MS = 9 * 60 * 60_000L

    class Fix(
        val latitude: Double,
        val longitude: Double,
        val accuracyMeters: Int,
        val altitude: Double?,          // metres above sea level
        val altitudeAccuracy: Double?,  // metres
        val heading: Double?,           // degrees 0–360, only when moving
        val speed: Double?,             // m/s
        val timestamp: String,          // ISO 8601, UTC
        val provider: String,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("latitude", latitude); put("longitude", longitude); put("accuracy_m", accuracyMeters)
            put("altitude", altitude ?: JSONObject.NULL); put("altitude_accuracy", altitudeAccuracy ?: JSONObject.NULL)
            put("heading", heading ?: JSONObject.NULL); put("speed", speed ?: JSONObject.NULL)
            put("timestamp", timestamp); put("provider", provider)
        }
    }

    fun permitted(c: Context) =
        c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * Gets a fresh fix (no cached positions) within [timeoutMs], then calls [done] on the main
     * thread with the fix, or null and the reason.
     */
    /**
     * Gets a fresh fix (no cached positions), then calls [done] on the main thread with the fix, or
     * null and the reason. Tries the most accurate source first — satellites — and if that can't
     * get a fix in time (indoors, for example) falls back to the system's fused source and then to
     * Wi-Fi/cell, sharing [timeoutMs] between them.
     */
    fun get(c: Context, timeoutMs: Long = 20_000, done: (Fix?, String?) -> Unit) {
        if (!permitted(c)) { done(null, "Location permission was denied by the user."); return }
        val lm = c.getSystemService(LocationManager::class.java)
        val on = lm != null && (Build.VERSION.SDK_INT < 28 || lm.isLocationEnabled)
        if (!on) { done(null, "Location is switched off on this phone."); return }

        val providers = listOfNotNull(
            LocationManager.GPS_PROVIDER.takeIf { hasFine(c) && runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) },
            if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER.takeIf { lm.allProviders.contains(it) } else null,
            LocationManager.NETWORK_PROVIDER.takeIf { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) },
        )
        if (providers.isEmpty()) { done(null, "Location signal unavailable (GNSS/Wi-Fi/cell fix failed)."); return }

        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var lastError = "Location signal unavailable (GNSS/Wi-Fi/cell fix failed)."
        fun attempt(index: Int) {
            val left = deadline - SystemClock.elapsedRealtime()
            if (index >= providers.size || left <= 500) {
                done(null, if (left <= 500) "Location request timed out before a high-accuracy fix was obtained." else lastError)
                return
            }
            // Satellites get most of the time; later sources share what's left.
            val slice = if (index == providers.lastIndex) left else minOf(left, if (index == 0) timeoutMs * 3 / 5 else left / 2)
            single(c, lm, providers[index], slice) { loc, err ->
                if (loc != null) done(toFix(loc), null)
                else { lastError = err ?: lastError; attempt(index + 1) }
            }
        }
        attempt(0)
    }

    /** One fresh fix from one provider within [timeoutMs]; result on the main thread. */
    @Suppress("MissingPermission")
    private fun single(c: Context, lm: LocationManager, provider: String, timeoutMs: Long, done: (Location?, String?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        var finished = false
        var cleanup: () -> Unit = {}
        fun finish(loc: Location?, err: String?) {
            if (finished) return
            finished = true
            cleanup()
            main.post { done(loc, err) }
        }
        val timeout = Runnable { finish(null, "Location request timed out before a high-accuracy fix was obtained.") }
        runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                val cancel = android.os.CancellationSignal()
                cleanup = { main.removeCallbacks(timeout); runCatching { cancel.cancel() } }
                lm.getCurrentLocation(provider, cancel, c.mainExecutor) { loc ->
                    finish(loc, if (loc == null) "Location signal unavailable (GNSS/Wi-Fi/cell fix failed)." else null)
                }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(loc: Location) { finish(loc, null) }
                    @Deprecated("old API") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                    override fun onProviderEnabled(p: String) {}
                    override fun onProviderDisabled(p: String) { finish(null, "Location signal unavailable (GNSS/Wi-Fi/cell fix failed).") }
                }
                cleanup = { main.removeCallbacks(timeout); runCatching { lm.removeUpdates(listener) } }
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
            main.postDelayed(timeout, timeoutMs)
        }.onFailure {
            finish(null, if (it is SecurityException) "Location permission was denied by the user."
                else "An unknown geolocation error occurred: ${it.message}")
        }
    }

    private fun hasFine(c: Context) =
        c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun toFix(l: Location): Fix {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        // Location.time is wall-clock; fall back to "now minus age" if it looks unset.
        val t = if (l.time > 0) l.time else System.currentTimeMillis() -
            (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
        return Fix(
            latitude = l.latitude,
            longitude = l.longitude,
            accuracyMeters = Math.round(l.accuracy),
            altitude = if (l.hasAltitude()) l.altitude else null,
            altitudeAccuracy = if (Build.VERSION.SDK_INT >= 26 && l.hasVerticalAccuracy()) l.verticalAccuracyMeters.toDouble() else null,
            heading = if (l.hasBearing() && l.hasSpeed() && l.speed > 0.5f) l.bearing.toDouble() else null,
            speed = if (l.hasSpeed()) l.speed.toDouble() else null,
            timestamp = iso.format(Date(t)),
            provider = l.provider ?: "unknown",
        )
    }

    /**
     * Called when the app comes to the screen: takes a fix if allowed and due, saves it, and lets
     * the sync job send it. Does nothing without the permission.
     */
    @Volatile private var inFlight = false

    fun captureIfDue(c: Context) {
        if (BuildConfig.PLAY) return   // the Play Store version never sends the location
        if (!permitted(c) || Prefs.consentVersion == 0) return
        if (System.currentTimeMillis() - Prefs.lastLocationAt < MIN_INTERVAL_MS) return
        if (inFlight) return   // one request at a time (onResume can fire repeatedly)
        inFlight = true
        get(c.applicationContext) { fix, error ->
            inFlight = false
            // A failed attempt (indoors, signal off) is retried next time the app opens, not an hour later.
            if (fix == null) { Log.w(TAG, "Location: $error"); return@get }
            Prefs.lastLocationAt = System.currentTimeMillis()
            Prefs.pendingLocation = fix.toJson().toString()
            Log.i(TAG, "Location fix ±${fix.accuracyMeters} m via ${fix.provider}")
            SyncJob.soon(c.applicationContext)
        }
    }
}
