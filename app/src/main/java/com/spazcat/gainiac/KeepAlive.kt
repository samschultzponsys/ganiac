package com.spazcat.gainiac

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** Brings Gainiac back after a reboot and after it updates itself. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        // Other apps can send this receiver anything, so only act on the broadcasts we expect.
        val wanted = when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> true
            Intent.ACTION_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON", "com.htc.intent.action.QUICKBOOT_POWERON" -> prefs.startOnBoot
            else -> return
        }
        AppLog.add("${intent.action}: on=${prefs.active} wanted=$wanted")
        if (wanted && prefs.active) {
            GainService.start(context)
            // Many head units clear out background apps shortly after they start.
            KeepAliveJob.checkSoon(context)
        }
    }
}

/**
 * A safety net for head units that kill background apps when they sleep. Android runs it every 15 minutes
 * or so. When Gainiac is already running it does nothing.
 */
class KeepAliveJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (Prefs(this).active && !GainService.running) {
            AppLog.add("Service was gone. Starting it again")
            GainService.start(this)
        }
        return false
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1
        private const val SOON_ID = 2
        private const val SOON_MS = 45_000L

        /** One extra check in under a minute, for moments when Gainiac is likely to be killed. */
        fun checkSoon(context: Context) {
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(SOON_ID, ComponentName(context, KeepAliveJob::class.java))
                    .setMinimumLatency(SOON_MS)
                    .setOverrideDeadline(2 * SOON_MS)
                    .build(),
            )
        }

        fun update(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val prefs = Prefs(context)
            if (!prefs.active) {
                scheduler.cancel(SOON_ID)
                return scheduler.cancel(ID)
            }
            val pending = scheduler.getPendingJob(ID)
            if (pending != null && pending.isPersisted == prefs.startOnBoot) return
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, KeepAliveJob::class.java))
                    .setPeriodic(JobInfo.getMinPeriodMillis())
                    .setPersisted(prefs.startOnBoot)
                    .build(),
            )
        }
    }
}
