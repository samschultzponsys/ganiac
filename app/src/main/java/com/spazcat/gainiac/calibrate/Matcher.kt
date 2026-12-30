package com.spazcat.gainiac.calibrate

import com.spazcat.gainiac.audio.MAX_GAIN_DB
import com.spazcat.gainiac.audio.MIN_GAIN_DB
import kotlin.math.roundToInt

data class MatchApp(val key: String, val label: String)

data class Reading(val rmsDb: Float, val peakDb: Float)

sealed interface Step {
    /** Waiting for the user to open [app] and play something. Any other chosen app is fine too. */
    data class Open(val app: MatchApp) : Step

    /** [progress] stays 0 while the sound is still settling. */
    data class Listening(val app: MatchApp, val progress: Float) : Step

    /** Every app has its gain. */
    data object Done : Step
}

/**
 * Listens to each app once, then brings them all to one loudness: loud apps go down, quiet apps go up.
 * No Android calls. [setGain] is called whenever an app should be heard at a given gain.
 */
class Matcher(val apps: List<MatchApp>, private val setGain: (MatchApp, Int) -> Unit) {
    /** What was heard of each finished app. Null means it could not be measured, so its gain is set by ear. */
    val heard = linkedMapOf<String, Reading?>()
    val gains = apps.associateTo(linkedMapOf()) { it.key to 0 }

    private var averager = LevelAverager()
    private var firstPlaying = emptyMap<String, Long>()
    private var startedAt = 0L
    private var lastPlaying = 0L

    var step: Step = Step.Done
        private set

    init {
        // Every app is measured without gain, so readings compare whatever order the ROM runs effects in.
        apps.forEach { setGain(it, 0) }
        next()
    }

    private fun next() {
        val app = apps.find { it.key !in heard }
        if (app != null) step = Step.Open(app) else finish()
    }

    /** Call every [LevelAverager.INTERVAL_MS]. [reading] belongs to the app being listened to, or null if there is none. */
    fun tick(now: Long, playing: Set<String>, reading: Reading?) {
        firstPlaying = playing.associateWith { firstPlaying[it] ?: now }
        when (val s = step) {
            is Step.Open -> apps
                // Ignore blips such as a preview in a menu: an app has to keep playing for a moment.
                .filter { it.key !in heard && now - (firstPlaying[it.key] ?: now) >= START_MS }
                .maxByOrNull { firstPlaying.getValue(it.key) } // the one opened last
                ?.let {
                    averager = LevelAverager()
                    startedAt = now
                    lastPlaying = now
                    step = Step.Listening(it, 0f)
                }

            is Step.Listening -> {
                if (s.app.key in playing) lastPlaying = now else if (now - lastPlaying > GONE_MS) return next()
                if (now - startedAt < SETTLE_MS) return
                if (reading != null) averager.add(reading.rmsDb, reading.peakDb)
                when {
                    averager.settled -> done(s.app, Reading(averager.averageDb!!, averager.peakDb))
                    averager.count == 0 && now - startedAt > NO_READING_MS && lastPlaying == now -> done(s.app, null)
                    else -> step = s.copy(progress = averager.progress)
                }
            }

            Step.Done -> Unit
        }
    }

    private fun done(app: MatchApp, reading: Reading?) {
        heard[app.key] = reading
        next()
    }

    /** Leaves the current app to be set by ear. */
    fun skip() {
        when (val s = step) {
            is Step.Open -> done(s.app, null)
            is Step.Listening -> done(s.app, null)
            Step.Done -> Unit
        }
    }

    private fun finish() {
        val levels = heard.mapNotNull { (key, reading) -> reading?.let { key to it } }.toMap()
        if (levels.size > 1) {
            val loudest = levels.values.maxOf { it.rmsDb }
            val quietest = levels.values.minOf { it.rmsDb }
            // Meet in the middle, but lower if a boosted app's peaks would then lean hard on the limiter.
            val target = minOf((loudest + quietest) / 2, levels.values.minOf { LIMIT_DB - (it.peakDb - it.rmsDb) })
            // Rounding the loudest app first keeps the differences between apps exact.
            val rounded = loudest + clamp((target - loudest).roundToInt())
            levels.forEach { (key, reading) -> gains[key] = clamp((rounded - reading.rmsDb).roundToInt()) }
        }
        step = Step.Done
        apps.forEach { setGain(it, gains.getValue(it.key)) }
    }

    /** Fine-tuning by ear, once everything is measured. */
    fun nudge(key: String, by: Int) {
        val app = apps.find { it.key == key } ?: return
        if (step != Step.Done) return
        gains[key] = clamp(gains.getValue(key) + by)
        setGain(app, gains.getValue(key))
    }

    private fun clamp(db: Int) = db.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)

    companion object {
        const val START_MS = 3_000L
        const val SETTLE_MS = 4_000L
        const val GONE_MS = 8_000L
        const val NO_READING_MS = 14_000L

        /** The limiter works from -1 dB. Rare peaks up to 6 dB over that are not audible as squashing. */
        const val LIMIT_DB = 5f
    }
}
