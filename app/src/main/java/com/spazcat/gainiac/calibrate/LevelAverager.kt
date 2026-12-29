package com.spazcat.gainiac.calibrate

import kotlin.math.log10
import kotlin.math.pow

/**
 * Turns many short level readings into one figure for how loud an app usually is.
 *
 * Quiet gaps would drag a plain average down, so they are left out in the same way broadcast loudness
 * meters do it: drop near silence, average, drop what is far below that average, average again.
 */
class LevelAverager {
    private val samples = mutableListOf<Float>()
    private val history = ArrayDeque<Float>()

    var peakDb = SILENCE_DB
        private set

    /** Current estimate in dB, or null while nothing but silence was heard. */
    var averageDb: Float? = null
        private set

    val count get() = samples.size

    fun add(rmsDb: Float, peakDb: Float) {
        if (rmsDb <= GATE_DB) return
        samples += rmsDb
        this.peakDb = maxOf(this.peakDb, peakDb)
        val rough = mean(samples)
        val now = mean(samples.filter { it >= rough - RELATIVE_GATE_DB })
        averageDb = now
        history += now
        if (history.size > STEADY_SAMPLES) history.removeFirst()
    }

    /** True once the estimate has stopped moving, or after so long that it is not going to. */
    val settled: Boolean
        get() = count >= MAX_SAMPLES ||
            count >= MIN_SAMPLES && history.size == STEADY_SAMPLES && history.max() - history.min() <= STEADY_DB

    /** True if it had to give up waiting, so the result deserves less trust. */
    val uneven: Boolean get() = history.isNotEmpty() && history.max() - history.min() > STEADY_DB

    val progress: Float get() = if (settled) 1f else (count.toFloat() / MIN_SAMPLES).coerceAtMost(0.95f)

    private fun mean(values: List<Float>) = (10 * log10(values.sumOf { 10.0.pow(it / 10.0) } / values.size)).toFloat()

    companion object {
        /** Readings are taken every [INTERVAL_MS]. */
        const val INTERVAL_MS = 250L
        const val SILENCE_DB = -96f
        private const val GATE_DB = -70f
        private const val RELATIVE_GATE_DB = 10f
        private const val MIN_SAMPLES = 60 // 15 s of sound
        private const val STEADY_SAMPLES = 20 // over the last 5 s
        private const val STEADY_DB = 1f
        private const val MAX_SAMPLES = 180 // 45 s
    }
}
