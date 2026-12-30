package com.spazcat.gainiac.calibrate

import android.content.Context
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

/** Runs a [Calibrator] against the real device. Main thread only. */
class CalibrationController(context: Context, private val engine: GainEngine) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val meter = LevelMeter()
    private val listeners = mutableSetOf<() -> Unit>()
    private var before: Map<String, AppControl> = emptyMap()
    private val touched = mutableSetOf<String>()

    var calibrator: Calibrator? = null
        private set
    val active get() = calibrator != null

    /** True while the Calibrate screen is showing. It asks the question itself, so no pop-up is needed. */
    var screenOpen = false
        set(value) {
            field = value
            changed()
        }

    /** The live level of the app being listened to, or null if it cannot be measured. */
    var liveDb: Float? = null
        private set

    private val tick = object : Runnable {
        override fun run() {
            val c = calibrator ?: return
            val state = engine.state
            if (!state.running) {
                cancel()
                return
            }
            val playing = state.sessions.filter { it.active }.map { CalApp(it.app, it.label) }.distinctBy { it.key }
            val volume = volume()
            c.tick(SystemClock.elapsedRealtime(), playing, read(c, state, volume), volume)
            changed()
            main.postDelayed(this, LevelAverager.INTERVAL_MS)
        }
    }

    fun observe(listener: () -> Unit) {
        listeners += listener
        listener()
    }

    fun stopObserving(listener: () -> Unit) {
        listeners -= listener
    }

    private fun changed() = listeners.toList().forEach { it() }

    fun start() {
        if (active || !engine.state.running) return
        AppLog.add("Calibration started")
        before = engine.state.controls
        touched.clear()
        calibrator = Calibrator { app, gain ->
            touched += app.key
            engine.setControl(app.key, AppControl(true, gain), save = false)
        }
        tick.run()
    }

    fun nudge(by: Int) = act { it.nudge(by) }

    fun accept() = act {
        AppLog.add("Calibration: accepted ${it.step} at volume ${volume()}")
        it.accept()
    }

    fun again() = act { it.again(SystemClock.elapsedRealtime()) }
    fun skip() = act { it.skip() }
    fun cutAll(by: Int) = act { it.cutAll(by) }

    private fun act(block: (Calibrator) -> Unit) {
        calibrator?.let(block)
        changed()
    }

    /** Keeps the accepted levels. An app that was still being worked on goes back to what it had. */
    fun finish() {
        val c = calibrator ?: return
        AppLog.add("Calibration finished: " + c.results.joinToString { "${it.app.key} ${it.gainDb} dB (level ${it.levelDb}, peak ${it.peakDb})" })
        val results = c.results.toList()
        end(keep = results.mapTo(mutableSetOf()) { it.app.key })
        results.forEach { engine.setControl(it.app.key, AppControl(true, it.gainDb)) }
    }

    /** Puts every app back to how it was. */
    fun cancel() {
        if (!active) return
        AppLog.add("Calibration cancelled")
        end(keep = emptySet())
    }

    private fun end(keep: Set<String>) {
        main.removeCallbacks(tick)
        meter.release()
        liveDb = null
        calibrator = null
        for (app in touched - keep) before[app]?.let { engine.setControl(app, it) } ?: engine.remove(app)
        changed()
    }

    private fun read(c: Calibrator, state: EngineState, volume: Volume): Reading? {
        val app = (c.step as? Step.Listening)?.app ?: (c.step as? Step.Confirm)?.app
        val session = state.sessions.find { it.app == app?.key && it.active }?.sessionId
        if (session == null) {
            liveDb = null
            return null
        }
        val raw = meter.read(session)
        // DynamicsProcessing takes over the volume step, so the meter sees the app's own level. LoudnessEnhancer
        // does not, so there the volume has to be taken back out.
        val offset = if (state.kind == EffectKind.LOUDNESS) volume.db ?: 0f else 0f
        val reading = raw?.takeIf { it.rmsDb > LevelAverager.SILENCE_DB + 1 }?.let { Reading(it.rmsDb - offset, it.peakDb - offset) }
        liveDb = reading?.rmsDb
        return reading
    }

    private fun volume(): Volume {
        val index = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (audio.isVolumeFixed) return Volume(index, null)
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        val device = PREFERRED_OUTPUTS.firstOrNull { it in outputs } ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val db = runCatching { audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, device) }.getOrNull()
        return Volume(index, db?.takeIf { it.isFinite() && it > -90f })
    }

    private companion object {
        val PREFERRED_OUTPUTS = listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        )
    }
}
