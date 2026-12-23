package dev.aodlyrics

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * Background syncing with the developer's server, run by Android's own job scheduler (built into
 * every Android version the app supports, so no extra library). Android runs it only when there's
 * a network, batches it with other apps' work to save battery, retries with growing back-off after
 * a failure, and keeps it scheduled across reboots.
 *
 * Each run: register if needed → send consent changes → send crash reports → send diagnostics →
 * fetch the signed settings → check for an update. Each step is skipped when there's nothing to do.
 */
class SyncJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            val ok = runCatching { runOnce(applicationContext) }.getOrElse {
                Log.w(TAG, "Sync failed: $it"); false
            }
            // false = done; true = try again later with back-off.
            jobFinished(params, !ok && params.jobId == ONE_SHOT)
        }.also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return true   // Android stopped us (e.g. the network went): run again later.
    }

    companion object {
        private const val TAG = "AodLyrics"
        private const val PERIODIC = 3101
        private const val ONE_SHOT = 3102

        /** Schedules the regular sync. Safe to call often: an identical job is kept, not doubled. */
        fun schedule(context: Context) {
            if (!Api.enabled || Prefs.consentVersion == 0) return
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            val hours = minOf(RemoteConfig.configPollHours, RemoteConfig.telemetryIntervalHours).toLong()
            val existing = js.getPendingJob(PERIODIC)
            if (existing != null && existing.intervalMillis == hours * 3_600_000L) return
            js.schedule(
                JobInfo.Builder(PERIODIC, ComponentName(context, SyncJob::class.java))
                    .setRequiredNetworkType(network())
                    .setPeriodic(hours * 3_600_000L)
                    .setPersisted(true)
                    .build(),
            )
        }

        /** Runs a sync soon (when there's a network), e.g. after consent changes or a crash. */
        fun soon(context: Context) {
            if (!Api.enabled || Prefs.consentVersion == 0) return
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            js.schedule(
                JobInfo.Builder(ONE_SHOT, ComponentName(context, SyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setOverrideDeadline(6 * 3_600_000L)
                    .setPersisted(true)
                    .build(),
            )
        }

        /** Stops all syncing (used when the person withdraws consent). */
        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.run { cancel(PERIODIC); cancel(ONE_SHOT) }
        }

        private fun network() =
            if (RemoteConfig.wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY

        /** One full sync. Returns false if something should be retried. */
        fun runOnce(context: Context): Boolean {
            Prefs.init(context)
            if (!Api.enabled || Prefs.consentVersion == 0) return true
            if (!Api.ensureRegistered(context)) return false
            var ok = true
            if (Prefs.consentDirty) ok = Api.sendConsent(context) && ok
            // (A backup from the GitHub version could bring one along: the Play Store version never sends it.)
            if (BuildConfig.PLAY) Prefs.pendingLocation = ""
            Prefs.pendingLocation.takeIf { it.isNotBlank() }?.let { pending ->
                val sent = runCatching { Api.sendLocation(org.json.JSONObject(pending)) }.getOrDefault(false)
                if (sent) Prefs.pendingLocation = ""
                ok = sent && ok
            }
            Telemetry.dailyReport(context)
            ok = Telemetry.flushCrashes() && ok
            ok = Telemetry.flush() && ok
            val stale = System.currentTimeMillis() - Prefs.lastConfigFetch > RemoteConfig.configPollHours * 3_600_000L
            if (stale) ok = Api.refreshConfig() && ok
            if (!BuildConfig.PLAY && RemoteConfig.flag("auto_update_check", true)) Api.checkUpdate(context)
            Log.i(TAG, "Sync done (ok=$ok, config v${Prefs.configVersion})")
            schedule(context)   // re-tune the interval if the developer changed it
            return ok
        }
    }
}
