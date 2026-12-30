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
            Intent.ACTION_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON" -> prefs.startOnBoot
            else -> return
        }
        AppLog.add("${intent.action}: on=${prefs.active} wanted=$wanted")
        if (wanted && prefs.active) GainService.start(context)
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

        fun update(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val prefs = Prefs(context)
            if (!prefs.active) return scheduler.cancel(ID)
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
