package dev.aodlyrics

import android.app.Application

/** App-wide startup: settings, the crash catcher, the developer's signed settings, and background sync. */
class AodApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Telemetry.init(this)
        RemoteConfig.loadCached()  // last verified settings from the developer; no network here
        Diagnostics.init(this)     // catch crashes from anywhere, including the background service
        SyncJob.schedule(this)     // only once the terms are accepted and a server is set
    }
}
