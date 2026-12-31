package com.spazcat.gainiac.calibrate

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.spazcat.gainiac.AppLog
import com.spazcat.gainiac.audio.AppControl
import com.spazcat.gainiac.audio.EffectKind
import com.spazcat.gainiac.audio.EngineState
import com.spazcat.gainiac.audio.GainEngine

/** Runs a [Matcher] against the real device. Main thread only. */
class MatchController(private val context: Context, private val engine: GainEngine) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val meter = LevelMeter()
    private val listeners = mutableSetOf<() -> Unit>()
    private var before: Map<String, AppControl> = emptyMap()
    private var engineOffSince = 0L
    private var lastScan = 0L
    private var waitingFor: String? = null
    private var waitingSince = 0L // since the user could have started playing [waitingFor]

    /** Set when an app was opened a while ago and still nothing is heard from it. */
    var trouble: Trouble? = null
        private set

    enum class Trouble { NO_PERMISSION, OTHER_APP, NOTHING }

    /** The other apps that are playing right now, so the user can see what Gainiac does hear. */
    var hearing: List<String> = emptyList()
        private set

    var matcher: Matcher? = null
        private set

    /** True while apps are being listened to, but not while the result is shown. */
    val measuring get() = matcher.let { it != null && it.step != Step.Done }

    /** The app the user opened from the result to hear how it sounds now. */
    var checking: MatchApp? = null
        private set

    /** True while the wizard is on screen. It says everything itself, so no pop-up is needed. */
    var screenOpen = false
        set(value) {
            field = value
            if (value) checking = null
            changed()
        }

    private val tick = object : Runnable {
        override fun run() {
            val m = matcher ?: return
            val state = engine.state
            val now = SystemClock.elapsedRealtime()
            // The engine may need a moment to start, but if it stays off someone turned Gainiac off.
            if (state.running) engineOffSince = now else if (now - engineOffSince > ENGINE_START_MS) return cancel()
            // Do not rely on Android announcing new sounds: some head units do not.
            if (now - lastScan > SCAN_MS) {
                lastScan = now
                engine.requestRescan()
            }
            lookForTrouble(m, state, now)
            m.tick(now, state.sessions.filter { it.active }.mapTo(mutableSetOf()) { it.app }, read(m, state))
            changed()
            if (measuring) main.postDelayed(this, LevelAverager.INTERVAL_MS) else measured(m)
        }
    }

    private fun lookForTrouble(m: Matcher, state: EngineState, now: Long) {
        val app = (m.step as? Step.Open)?.app
        hearing = state.sessions.filter { it.active && it.app != app?.key }.map { it.label }.distinct()
        // The clock runs while the user is in the other app, where they cannot see the wizard.
        if (app == null || app.key != waitingFor || screenOpen) {
            if (app == null || app.key != waitingFor) trouble = null
            waitingFor = app?.key
            waitingSince = now
            return
        }
        if (trouble != null || now - waitingSince < TROUBLE_MS || !state.running) return
        trouble = when {
            !state.dumpGranted -> Trouble.NO_PERMISSION
            hearing.isNotEmpty() -> Trouble.OTHER_APP
            else -> Trouble.NOTHING
        }
        AppLog.add("Nothing heard from ${app.key}: $trouble, hearing $hearing, sessions ${state.sessions}")
        engine.keepSnapshot("while waiting for ${app.key}")
    }

    fun observe(listener: () -> Unit) {
        listeners += listener
        listener()
    }

    fun stopObserving(listener: () -> Unit) {
        listeners -= listener
    }

    private fun changed() = listeners.toList().forEach { it() }

    /** The media volume when the user said it was right. Only ever read, never set. */
    private var likedVolume: Int? = null

    /** The volume to go back to, as "wanted to now", if it was changed since. Null if Android cannot tell. */
    val volumeMoved: Pair<Int, Int>?
        get() = likedVolume?.let { it to audio.getStreamVolume(AudioManager.STREAM_MUSIC) }?.takeIf { it.first != it.second }

    /** With [byEar] nothing is measured. */
    fun start(apps: List<MatchApp>, baseline: MatchApp, byEar: Boolean = false) {
        cancel()
        AppLog.add("Matching ${apps.joinToString { it.key }} to ${baseline.key}${if (byEar) " by ear" else ""}")
        before = engine.state.controls
        engineOffSince = SystemClock.elapsedRealtime()
        waitingFor = null
        trouble = null
        // Only tried out at first. It is saved once every app is done.
        val m = Matcher(apps, baseline, listen = !byEar) { app, gain -> engine.setControl(app.key, AppControl(true, gain), save = matcher?.step == Step.Done) }
        matcher = m
        likedVolume = null
        tick.run()
    }

    fun skip() {
        val m = matcher ?: return
        m.skip()
        if (m.step == Step.Done) measured(m) else changed()
    }

    fun acceptVolume() {
        val m = matcher ?: return
        likedVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        AppLog.add("Baseline ${m.baseline.key} heard ${m.heard[m.baseline.key]} at volume $likedVolume")
        m.acceptVolume()
        if (m.step == Step.Done) measured(m) else changed()
    }

    private fun measured(m: Matcher) {
        main.removeCallbacks(tick)
        meter.release()
        AppLog.add("Matched: " + m.apps.joinToString { "${it.key} ${m.gains[it.key]} dB (heard ${m.heard[it.key]})" })
        m.apps.forEach { engine.setControl(it.key, AppControl(true, m.gains.getValue(it.key))) }
        changed()
    }

    fun nudge(key: String, by: Int) {
        matcher?.nudge(key, by)
        changed()
    }

    /** Opens an app for the user. During the result, a pop-up then lets them fine-tune it from there. */
    fun open(app: MatchApp): Boolean {
        val intent = launchIntent(context, app.key) ?: return false
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            return false
        }
        if (matcher?.step == Step.Done) checking = app
        return true
    }

    /** Keeps the result, which is already saved. */
    fun finish() {
        matcher = null
        checking = null
        changed()
    }

    /** Puts every app back to how it was. */
    fun cancel() {
        val m = matcher ?: return
        AppLog.add("Matching undone")
        main.removeCallbacks(tick)
        meter.release()
        matcher = null
        checking = null
        for (app in m.apps) before[app.key]?.let { engine.setControl(app.key, it) } ?: engine.remove(app.key)
        changed()
    }

    private fun read(m: Matcher, state: EngineState): Reading? {
        val app = (m.step as? Step.Listening)?.app ?: return null
        val session = state.sessions.find { it.app == app.key && it.active }?.sessionId ?: return null
        val raw = meter.read(session)?.takeIf { it.rmsDb > LevelAverager.SILENCE_DB + 1 } ?: return null
        // DynamicsProcessing takes over the volume step, so the meter sees the app's own level. LoudnessEnhancer
        // does not, so there the volume has to be taken back out.
        val offset = if (state.kind == EffectKind.LOUDNESS) volumeDb() ?: 0f else 0f
        return Reading(raw.rmsDb - offset, raw.peakDb - offset)
    }

    private fun volumeDb(): Float? {
        if (audio.isVolumeFixed) return null
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        val device = PREFERRED_OUTPUTS.firstOrNull { it in outputs } ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val index = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        return runCatching { audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, device) }.getOrNull()?.takeIf { it.isFinite() && it > -90f }
    }

    companion object {
        private const val ENGINE_START_MS = 5_000L
        private const val SCAN_MS = 2_000L
        private const val TROUBLE_MS = 30_000L
        private val PREFERRED_OUTPUTS = listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        )

        fun launchIntent(context: Context, app: String): Intent? = context.packageManager.run {
            getLaunchIntentForPackage(app) ?: getLeanbackLaunchIntentForPackage(app)
        }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
