package dev.aodlyrics

import android.app.Application

/** App-wide startup: settings, the crash catcher, and the remote settings file. */
class AodApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Diagnostics.init(this)   // catch crashes from anywhere, including the background service
        RemoteConfig.load(this)
    }
}
