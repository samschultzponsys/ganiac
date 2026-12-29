package com.spazcat.gainiac.calibrate

import android.media.audiofx.AudioEffect
import android.media.audiofx.Visualizer
import com.spazcat.gainiac.AppLog

/**
 * Reads how loud one app's session is, using Android's own measuring effect. It only looks at numbers: no
 * audio is captured, stored or replayed. Android asks for the microphone permission for this.
 */
class LevelMeter {
    private var meter: Visualizer? = null
    private var failed = 0
    var sessionId = 0
        private set

    /** The level of [session] now, or null if it cannot be measured. */
    fun read(session: Int): Reading? {
        if (session <= 0) return null // never the global mix
        if (session != sessionId) {
            release()
            sessionId = session
            failed = 0
        }
        if (failed >= MAX_FAILURES) return null
        return try {
            val m = meter ?: open(session)
            val out = Visualizer.MeasurementPeakRms()
            check(m.getMeasurementPeakRms(out) == Visualizer.SUCCESS) { "reading failed" }
            Reading(out.mRms / 100f, out.mPeak / 100f)
        } catch (e: RuntimeException) {
            if (++failed == MAX_FAILURES) AppLog.add("Session $session: level cannot be measured", e)
            closeMeter()
            null
        }
    }

    private fun open(session: Int): Visualizer {
        val m = Visualizer(session)
        meter = m
        check(m.setMeasurementMode(Visualizer.MEASUREMENT_MODE_PEAK_RMS) == AudioEffect.SUCCESS) { "measuring not supported" }
        check(m.setEnabled(true) == AudioEffect.SUCCESS) { "meter would not start" }
        AppLog.add("Session $session: level meter attached")
        return m
    }

    private fun closeMeter() {
        meter?.runCatching { release() }
        meter = null
    }

    fun release() {
        closeMeter()
        sessionId = 0
    }

    private companion object { const val MAX_FAILURES = 5 }
}
