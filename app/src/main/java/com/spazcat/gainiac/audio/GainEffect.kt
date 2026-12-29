package com.spazcat.gainiac.audio

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import kotlin.math.roundToInt

const val MIN_GAIN_DB = -20
const val MAX_GAIN_DB = 20

enum class EffectKind(val label: String) {
    DYNAMICS("DynamicsProcessing"),
    LOUDNESS("LoudnessEnhancer"),
}

/** One gain effect on one audio session. Every call can throw a RuntimeException from the platform. */
sealed class GainEffect(val fx: AudioEffect) {
    abstract fun setGain(db: Float)

    /** The gain the audio system reports back, to catch effects that silently ignore us. */
    abstract fun readGain(): Float

    private class Dynamics(sessionId: Int) : GainEffect(DynamicsProcessing(PRIORITY, sessionId, config())) {
        private val dp get() = fx as DynamicsProcessing
        override fun setGain(db: Float) = dp.setInputGainAllChannelsTo(db)
        override fun readGain() = dp.getInputGainByChannelIndex(0)
    }

    // Test-only alternative. It has its own compressor, and some ROMs ignore negative gain.
    private class Loudness(sessionId: Int) : GainEffect(LoudnessEnhancer(sessionId)) {
        private val le get() = fx as LoudnessEnhancer
        override fun setGain(db: Float) = le.setTargetGain((db * 100).roundToInt())
        override fun readGain() = le.targetGain / 100f
    }

    companion object {
        private const val PRIORITY = 100

        /** Creates the effect at 0 dB, not yet enabled. */
        fun create(kind: EffectKind, sessionId: Int): GainEffect {
            // Session 0 is the whole car's output. Nothing may ever attach there.
            require(sessionId > 0) { "refusing to attach to global session $sessionId" }
            return when (kind) {
                EffectKind.DYNAMICS -> Dynamics(sessionId)
                EffectKind.LOUDNESS -> Loudness(sessionId)
            }
        }

        /** Input gain and a peak limiter only. All tone-shaping stages are absent. */
        private fun config(): DynamicsProcessing.Config =
            DynamicsProcessing.Config.Builder(
                // The only variant Android's own engine implements. It rejects VARIANT_FAVOR_TIME_RESOLUTION.
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                1, // The platform copies this channel to however many the session has.
                false, 0, // pre-EQ
                false, 0, // multiband compressor
                false, 0, // post-EQ
                true, // limiter
            )
                .setPreferredFrameDuration(10f)
                .setInputGainAllChannelsTo(0f)
                .setLimiterAllChannelsTo(
                    DynamicsProcessing.Limiter(
                        true, true,
                        0, // one link group: both channels are limited together, so the image does not shift
                        1f, // attack ms
                        60f, // release ms
                        10f, // ratio
                        -1f, // threshold dB
                        0f, // post gain dB
                    ),
                )
                .build()
    }
}
