package dev.aodlyrics

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Testing over USB only (protected by the DUMP permission, see the manifest). */
class DebugReceiver : BroadcastReceiver() {

    private companion object { const val LIVE_TEST_ID = 50 }

    /**
     * Experiment: an Android 16 "Live Update" (promoted ongoing notification). The system decides
     * whether to show it on the lock screen / real always-on display.
     */
    private fun postLiveTest(context: Context, text: String) {
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(
            android.app.NotificationChannel("live_test", "Live test", android.app.NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null); enableVibration(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
        )
        val parts = text.split("|")
        val n = android.app.Notification.Builder(context, "live_test")
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(parts.getOrNull(0) ?: text)
            .setContentText(parts.getOrNull(1).orEmpty())
            .setStyle(android.app.Notification.BigTextStyle().bigText(parts.getOrNull(1).orEmpty()))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
            .addExtras(android.os.Bundle().apply {
                putBoolean("android.requestPromotedOngoing", true) // Notification.EXTRA_REQUEST_PROMOTED_ONGOING
                putCharSequence("android.shortCriticalText", parts.getOrNull(2) ?: "") // status-bar chip text
            })
            .build()
        nm.notify(LIVE_TEST_ID, n)
    }
    override fun onReceive(context: Context, intent: Intent) {
        Prefs.init(context)
        val engine = LyricsListenerService.engine
        intent.getStringExtra("set_mode")?.let {
            if (it in listOf(Prefs.MODE_NOTIFICATION, Prefs.MODE_MEDIA, Prefs.MODE_FAKE_AOD)) {
                Prefs.displayMode = it
                engine?.onSettingsChanged()
            }
        }
        intent.getStringExtra("show_when")?.let {
            if (it == Prefs.SHOW_ALWAYS || it == Prefs.SHOW_ON_WAKE) Prefs.showWhen = it
        }
        intent.getStringExtra("live_test")?.let { postLiveTest(context, it) }
        if (intent.getBooleanExtra("live_clear", false)) {
            context.getSystemService(android.app.NotificationManager::class.java).cancel(LIVE_TEST_ID)
        }
        if (intent.hasExtra("aod_line")) { Prefs.aodLine = intent.getBooleanExtra("aod_line", true); engine?.refreshNow() }
        intent.getStringExtra("page_mode")?.let { Prefs.showWhen = it }
        if (intent.hasExtra("nav_on_aod")) { Prefs.navOnAod = intent.getBooleanExtra("nav_on_aod", false); engine?.refreshNow() }
        // Simulated Google Maps directions: "title|text"
        intent.getStringExtra("nav_test")?.let {
            val p = it.split("|")
            NavState.active = true
            NavState.title = p.getOrNull(0).orEmpty()
            NavState.text = p.getOrNull(1).orEmpty()
            engine?.onNavChanged()
        }
        if (intent.getBooleanExtra("nav_end", false)) { NavState.end(); engine?.onNavChanged() }
        if (intent.hasExtra("map_mode")) RoadMapView.debugMode = intent.getIntExtra("map_mode", 0)
        // Backup over USB: --ez backup_export true writes Android/data/dev.aodlyrics/files/aodlyrics-backup.zip,
        // --ez backup_import true reads it back.
        var backup = ""
        if (intent.getBooleanExtra("backup_export", false)) {
            backup = runCatching { Backup.usbFile(context).outputStream().use { "exported ${Backup.export(context, it)}" } }.getOrElse { "export failed: $it" }
        }
        if (intent.getBooleanExtra("backup_import", false)) {
            backup = runCatching { Backup.usbFile(context).inputStream().use { "imported ${Backup.import(context, it)}" } }.getOrElse { "import failed: $it" }
            engine?.onSettingsChanged()
        }
        if (intent.hasExtra("map_log")) RoadMapView.logFrames = intent.getBooleanExtra("map_log", false)
        // Test drive along the downloaded streets: --ez sim_drive true [--ef sim_kmh 50]
        var sim = ""
        if (intent.hasExtra("sim_drive")) {
            sim = if (intent.getBooleanExtra("sim_drive", false)) {
                SimDrive.start(intent.getFloatExtra("sim_kmh", 32f)).also { engine?.onNavChanged() }
            } else { SimDrive.stop(); "stopped" }
        }
        if (intent.getBooleanExtra("repeat_one", false)) engine?.setRepeatOne()
        if (intent.getBooleanExtra("play", false)) engine?.controller?.transportControls?.play()
        if (intent.getBooleanExtra("pause", false)) engine?.controller?.transportControls?.pause()
        if (intent.hasExtra("seek_ms")) engine?.controller?.transportControls?.seekTo(intent.getLongExtra("seek_ms", 0L))
        if (intent.getBooleanExtra("search_again", false)) engine?.searchAgain()
        // Developer server: point at a test server, run a sync now, or show the terms again.
        intent.getStringExtra("api_base")?.let { Prefs.apiBaseOverride = it; Prefs.deviceToken = ""; Prefs.lastConfigFetch = 0L; Log.i("AodLyrics", "API base: ${Api.base}") }
        if (intent.getBooleanExtra("sync_now", false)) Thread {
            val ok = runCatching { SyncJob.runOnce(context.applicationContext) }.getOrElse { Log.w("AodLyrics", "sync: $it"); false }
            Log.i("AodLyrics", "Sync now: ok=$ok token=${Prefs.deviceToken.isNotBlank()} config=v${Prefs.configVersion} " +
                "pending=${Telemetry.pendingCount()} update=${Prefs.pendingUpdate.isNotBlank()}")
        }.start()
        if (intent.getBooleanExtra("terms_reset", false)) Prefs.consentVersion = 0
        if (intent.getBooleanExtra("location_now", false)) { Prefs.lastLocationAt = 0L; PreciseLocation.captureIfDue(context) }
        intent.getStringExtra("track")?.let { Telemetry.track(it, org.json.JSONObject().put("test", true)) }
        val np = LyricsState.nowPlaying
        val l = LyricsState.lyrics
        val report = "backup='$backup' sim='$sim' simActive=${SimDrive.active} roads=${RoadData.roads.size} navTitle='${NavState.title}' navText='${NavState.text}' " + "engine=${engine != null} aodLine=${Prefs.aodLine} page=${Prefs.showWhen} nav=${NavState.shown()} aodPiece='${LyricsState.aodSegments.getOrNull(LyricsState.aodIndex)?.text}' suppressed=${LyricsEngine.suppressed} player=${np?.packageName} " +
            "song='${np?.title}' artist='${np?.artist}' durMs=${np?.durationMs} playing=${LyricsState.isPlaying} " +
            "line=${LyricsState.index}/${l?.synced?.size ?: 0} source=${l?.source} estimated=${l?.estimated} " +
            "status='${LyricsState.status}' current='${LyricsState.currentLine}'"
        Log.i("AodLyrics", "Debug: $report")
        // "adb shell am broadcast" prints this, so tests can read the app's state directly.
        resultData = report
    }
}
