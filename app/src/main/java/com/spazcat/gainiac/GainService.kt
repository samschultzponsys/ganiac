package com.spazcat.gainiac

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.Manifest
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import com.spazcat.gainiac.audio.EngineState
import com.spazcat.gainiac.calibrate.MatchPrompt

/** Keeps the process, and so the effects, alive while another app is on screen. */
class GainService : Service() {
    private val engine get() = (application as GainiacApp).engine
    private val matching get() = (application as GainiacApp).matching
    private val prompt by lazy { MatchPrompt(this) }
    private var shownText: String? = null
    private var measuring = false
    private val updater get() = (application as GainiacApp).updater
    private val onUpdate: () -> Unit = { announceUpdate() }

    /** The head unit woke up, or a screen saver ended. */
    private val wake = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            AppLog.add("Woke up: ${intent.action?.substringAfterLast('.')}")
            engine.requestRescan()
            updater.autoCheck()
        }
    }
    private val onMatching: () -> Unit = { matchingChanged() }
    private val observer: (EngineState) -> Unit = { updateNotification(it) }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        running = true
        getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            createNotificationChannel(NotificationChannel(UPDATE_CHANNEL, getString(R.string.update_channel), NotificationManager.IMPORTANCE_LOW))
        }
        goForeground()
        engine.start()
        engine.observe(observer)
        matching.observe(onMatching)
        updater.observe(onUpdate)
        // Sent only by the system, so no export flag is needed.
        registerReceiver(wake, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_DREAMING_STOPPED) })
        KeepAliveJob.update(this)
        updater.autoCheck()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TURN_OFF -> {
                Prefs(this).active = false
                KeepAliveJob.update(this)
                if (matching.measuring) matching.cancel()
                // Fade out first; onDestroy then has nothing left to release.
                engine.stop { if (!Prefs(this).active) stopSelf() else engine.start() }
            }
            ACTION_VOLUME_OK -> matching.acceptVolume()
            ACTION_LOUDER -> matching.checking?.let { matching.nudge(it.key, 1) }
            ACTION_QUIETER -> matching.checking?.let { matching.nudge(it.key, -1) }
            else -> if (Prefs(this).active) engine.start() else stopSelf()
        }
        // Android brings a sticky service back by itself if it has to kill it.
        return if (Prefs(this).active) START_STICKY else START_NOT_STICKY
    }

    /** Swiping Gainiac away from the recent apps kills the whole process on some head units. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (Prefs(this).active) KeepAliveJob.checkSoon(this)
    }

    override fun onDestroy() {
        if (Prefs(this).active) KeepAliveJob.checkSoon(this)
        running = false
        unregisterReceiver(wake)
        updater.stopObserving(onUpdate)
        matching.stopObserving(onMatching)
        if (matching.measuring) matching.cancel()
        prompt.cancel()
        engine.stopObserving(observer)
        engine.releaseNow()
        super.onDestroy()
    }

    private fun announceUpdate() {
        val version = updater.available?.version?.toString()
        val manager = getSystemService(NotificationManager::class.java)
        if (version == null) return manager.cancel(UPDATE_NOTIFICATION_ID)
        val prefs = Prefs(this)
        if (prefs.announcedVersion == version) return
        prefs.announcedVersion = version
        manager.notify(
            UPDATE_NOTIFICATION_ID,
            Notification.Builder(this, UPDATE_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.update_available, version))
                .setContentText(getString(R.string.update_tap))
                .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, ChangelogActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun matchingChanged() {
        if (measuring != matching.measuring) {
            measuring = matching.measuring
            goForeground()
        }
        prompt.update(matching)
    }

    /** Android only lets a background app measure levels while its service has the microphone type. */
    private fun goForeground() {
        val shown = notification(shownText ?: getString(R.string.notification_idle))
        when {
            Build.VERSION.SDK_INT >= 30 -> {
                val listening = measuring && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                startForeground(NOTIFICATION_ID, shown, if (listening) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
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
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "gain"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_TURN_OFF = "com.spazcat.gainiac.TURN_OFF"
        private const val UPDATE_CHANNEL = "updates"
        private const val UPDATE_NOTIFICATION_ID = 3

        /** True while the service exists in this process. */
        var running = false
            private set
        const val ACTION_VOLUME_OK = "com.spazcat.gainiac.VOLUME_OK"
        const val ACTION_LOUDER = "com.spazcat.gainiac.LOUDER"
        const val ACTION_QUIETER = "com.spazcat.gainiac.QUIETER"

        private fun intent(context: Context, action: String?) = Intent(context, GainService::class.java).setAction(action)

        /** Starts the service if the master switch is on. */
        fun start(context: Context) {
            if (!Prefs(context).active) return
            try {
                context.startForegroundService(intent(context, null))
            } catch (e: IllegalStateException) {
                // Android 12+ can refuse this in the background, unless the app is on the battery whitelist.
                AppLog.add("Android refused to start the service in the background", e)
            }
        }

        /** The master switch. */
        fun setActive(context: Context, on: Boolean) {
            Prefs(context).active = on
            if (on) start(context) else if (running) context.startService(intent(context, ACTION_TURN_OFF)) else KeepAliveJob.update(context)
        }
    }
}

fun formatDb(db: Int) = if (db > 0) "+$db dB" else "$db dB"
