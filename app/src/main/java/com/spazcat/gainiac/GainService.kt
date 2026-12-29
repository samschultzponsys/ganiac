package com.spazcat.gainiac

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import com.spazcat.gainiac.audio.EngineState
import com.spazcat.gainiac.calibrate.CalibrationPrompt

/** Keeps the process, and so the effects, alive while another app is on screen. */
class GainService : Service() {
    private val engine get() = (application as GainiacApp).engine
    private val calibration get() = (application as GainiacApp).calibration
    private val prompt by lazy { CalibrationPrompt(this) }
    private var shownText: String? = null
    private var calibrating = false
    private val onCalibration: () -> Unit = { calibrationChanged() }
    private val observer: (EngineState) -> Unit = { updateNotification(it) }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        goForeground()
        engine.start()
        engine.observe(observer)
        calibration.observe(onCalibration)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                calibration.cancel()
                // Fade out first; onDestroy then has nothing left to release.
                engine.stop { stopSelf() }
            }
            ACTION_CAL_ACCEPT -> calibration.accept()
            ACTION_CAL_UP -> calibration.nudge(1)
            ACTION_CAL_DOWN -> calibration.nudge(-1)
            else -> engine.start()
        }
        // Not sticky: every app starts switched off, so a restarted service would have nothing to apply.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        calibration.stopObserving(onCalibration)
        calibration.cancel()
        prompt.cancel()
        engine.stopObserving(observer)
        engine.releaseNow()
        super.onDestroy()
    }

    private fun calibrationChanged() {
        if (calibrating != calibration.active) {
            calibrating = calibration.active
            goForeground()
        }
        prompt.update(calibration)
    }

    /** Android only lets a background app measure levels while its service has the microphone type. */
    private fun goForeground() {
        val shown = notification(shownText ?: getString(R.string.notification_idle))
        when {
            Build.VERSION.SDK_INT >= 30 -> {
                val measuring = calibrating && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                startForeground(NOTIFICATION_ID, shown, if (measuring) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            }
            Build.VERSION.SDK_INT >= 29 -> startForeground(NOTIFICATION_ID, shown, 0)
            else -> startForeground(NOTIFICATION_ID, shown)
        }
    }

    private fun updateNotification(state: EngineState) {
        if (!state.running) return
        val on = state.sessions.filter { it.effect?.enabled == true }
            .distinctBy { it.app }
            .joinToString { "${it.label} ${formatDb(it.effect!!.targetDb)}" }
        val text = if (on.isEmpty()) getString(R.string.notification_idle) else on
        if (text == shownText) return
        shownText = text
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, intent(this, ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "gain"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.spazcat.gainiac.STOP"
        const val ACTION_CAL_ACCEPT = "com.spazcat.gainiac.CAL_ACCEPT"
        const val ACTION_CAL_UP = "com.spazcat.gainiac.CAL_UP"
        const val ACTION_CAL_DOWN = "com.spazcat.gainiac.CAL_DOWN"

        private fun intent(context: Context, action: String?) = Intent(context, GainService::class.java).setAction(action)

        fun start(context: Context) {
            context.startForegroundService(intent(context, null))
        }

        fun stop(context: Context) {
            context.startService(intent(context, ACTION_STOP))
        }
    }
}

fun formatDb(db: Int) = if (db > 0) "+$db dB" else "$db dB"
