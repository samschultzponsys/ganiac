package com.spazcat.gainiac

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import com.spazcat.gainiac.audio.EngineState

/** Keeps the process, and so the effects, alive while another app is on screen. */
class GainService : Service() {
    private val engine get() = (application as GainiacApp).engine
    private var shownText: String? = null
    private val observer: (EngineState) -> Unit = { updateNotification(it) }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        startForeground(NOTIFICATION_ID, notification(getString(R.string.notification_idle)))
        engine.start()
        engine.observe(observer)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Fade out first; onDestroy then has nothing left to release.
            engine.stop { stopSelf() }
        } else {
            engine.start()
        }
        // Not sticky: levels are not saved yet, so a restarted service would have nothing to apply.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        engine.stopObserving(observer)
        engine.releaseNow()
        super.onDestroy()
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
