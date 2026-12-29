package com.spazcat.gainiac.calibrate

import com.spazcat.gainiac.audio.MAX_GAIN_DB
import com.spazcat.gainiac.audio.MIN_GAIN_DB
import kotlin.math.roundToInt

data class CalApp(val key: String, val label: String)

/** The media volume, read only. [db] is null when the device cannot say what an index means. */
data class Volume(val index: Int, val db: Float?)

data class Reading(val rmsDb: Float, val peakDb: Float)

data class CalResult(val app: CalApp, val gainDb: Int, val levelDb: Float?, val peakDb: Float?)

sealed interface Step {
    /** Waiting for the user to open and play the next app. */
    data object Waiting : Step

    /** [progress] stays 0 while sound or volume is still settling. */
    data class Listening(val app: CalApp, val progress: Float, val levelDb: Float?) : Step

    /** "Is this the right level?" Stays until the user answers. */
    data class Confirm(val app: CalApp, val gainDb: Int, val levelDb: Float?, val uneven: Boolean) : Step

    /** The user matched this app with the volume knob. The gain takes over once the knob is back. */
    data class RestoreVolume(val app: CalApp, val gainDb: Int, val index: Int) : Step
}

/**
 * The calibration steps, with no Android calls. The first app is the reference; the others are matched to it.
 * [setGain] is called whenever an app should be heard at a given gain.
 */
class Calibrator(private val setGain: (CalApp, Int) -> Unit) {
    var step: Step = Step.Waiting
        private set
    val results = mutableListOf<CalResult>()
    val reference get() = results.firstOrNull()

    private val skipped = mutableSetOf<String>()
    private var averager = LevelAverager()
    private var firstPlaying = emptyMap<String, Long>()
    private var quietSince = 0L // when the current app was last started, restarted or had its volume changed
    private var lastPlaying = 0L
    private var lastVolume: Volume? = null
    private var referenceVolume: Volume? = null

    /** Call every [LevelAverager.INTERVAL_MS]. [reading] belongs to the app being listened to, or null if there is none. */
    fun tick(now: Long, playing: List<CalApp>, reading: Reading?, volume: Volume) {
        firstPlaying = playing.associate { it.key to (firstPlaying[it.key] ?: now) }
        val volumeMoved = lastVolume != null && lastVolume?.index != volume.index
        lastVolume = volume

        when (val s = step) {
            Step.Waiting -> playing
                // Ignore blips such as navigation prompts: an app has to keep playing for a moment.
                .filter { app -> app.key !in skipped && results.none { it.app.key == app.key } && now - firstPlaying.getValue(app.key) >= START_MS }
                .maxByOrNull { firstPlaying.getValue(it.key) } // the one opened last
                ?.let { listen(it, now) }

            is Step.Listening -> {
                if (playing.any { it.key == s.app.key }) {
                    lastPlaying = now
                } else if (now - lastPlaying > GONE_MS) {
                    step = Step.Waiting
                    return
                }
                if (volumeMoved) {
                    // Someone is still turning the knob. Begin again once it rests.
                    averager = LevelAverager()
                    quietSince = now
                }
                if (now - quietSince < SETTLE_MS) {
                    step = s.copy(progress = 0f, levelDb = null)
                    return
                }
                if (reading != null) averager.add(reading.rmsDb, reading.peakDb)
                when {
                    averager.settled -> confirm(s.app)
                    // Measuring is not allowed or not working here: go by ear.
                    averager.count == 0 && now - quietSince > NO_READING_MS && lastPlaying == now -> confirm(s.app)
                    else -> step = s.copy(progress = averager.progress, levelDb = averager.averageDb)
                }
            }

            is Step.RestoreVolume -> if (volume.index <= s.index) finish(s.app, s.gainDb)
            is Step.Confirm -> Unit
        }
    }

    private fun listen(app: CalApp, now: Long) {
        averager = LevelAverager()
        quietSince = now
        lastPlaying = now
        step = Step.Listening(app, 0f, null)
        // Every app is measured at the same gain, so readings compare whatever order the ROM runs effects in.
        setGain(app, 0)
    }

    private fun confirm(app: CalApp) {
        val level = averager.averageDb
        val target = reference?.levelDb?.plus(reference!!.gainDb)
        val gain = if (level != null && target != null) clamp((target - level).roundToInt()) else 0
        step = Step.Confirm(app, gain, level, averager.uneven)
        setGain(app, gain)
    }

    fun nudge(by: Int) {
        val s = step as? Step.Confirm ?: return
        step = s.copy(gainDb = clamp(s.gainDb + by))
        setGain(s.app, clamp(s.gainDb + by))
    }

    /** The user said yes, this is the right level. */
    fun accept() {
        val s = step as? Step.Confirm ?: return
        val now = lastVolume
        val before = referenceVolume
        if (reference == null) {
            referenceVolume = now
        } else if (now != null && before != null && now.index != before.index && now.db != null && before.db != null) {
            // They matched it with the knob instead. Turn that difference into gain.
            val gain = clamp((s.gainDb + now.db - before.db).roundToInt())
            if (now.index > before.index) {
                // Applying more gain while the knob is still up would be a jump in loudness.
                step = Step.RestoreVolume(s.app, gain, before.index)
                return
            }
            return finish(s.app, gain)
        }
        finish(s.app, s.gainDb)
    }

    private fun finish(app: CalApp, gain: Int) {
        results += CalResult(app, gain, averager.averageDb, averager.peakDb.takeIf { averager.count > 0 })
        step = Step.Waiting
        setGain(app, gain)
    }

    /** Measures the current app again from the start. */
    fun again(now: Long) {
        val app = currentApp() ?: return
        listen(app, now)
    }

    fun skip() {
        val app = currentApp() ?: return
        skipped += app.key
        setGain(app, 0)
        step = Step.Waiting
    }

    private fun currentApp() = when (val s = step) {
        is Step.Listening -> s.app
        is Step.Confirm -> s.app
        is Step.RestoreVolume -> s.app
        Step.Waiting -> null
    }

    /**
     * How far all gains could come down so that no app's peaks lean hard on the limiter. 0 when all is well.
     * Taking the same amount off every app keeps them matched; the volume knob makes up the difference.
     */
    fun suggestedCut(): Int {
        val over = results.maxOfOrNull { r -> r.peakDb?.let { it + r.gainDb - LIMITER_DB } ?: 0f } ?: 0f
        val room = (results.minOfOrNull { it.gainDb } ?: 0) - MIN_GAIN_DB
        return if (over > LIMITER_SLACK_DB) over.roundToInt().coerceAtMost(room) else 0
    }

    fun cutAll(by: Int) {
        results.replaceAll { it.copy(gainDb = clamp(it.gainDb - by)) }
        results.forEach { setGain(it.app, it.gainDb) }
    }

    private fun clamp(db: Int) = db.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)

    companion object {
        const val START_MS = 3_000L
        const val SETTLE_MS = 4_000L
        const val GONE_MS = 8_000L
        const val NO_READING_MS = 14_000L
        private const val LIMITER_DB = -1f
        private const val LIMITER_SLACK_DB = 6f // occasional peaks this far over are not audible as squashing
    }
}
