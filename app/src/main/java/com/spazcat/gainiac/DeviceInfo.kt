package com.spazcat.gainiac

import android.media.audiofx.AudioEffect
import android.os.Build

object DeviceInfo {
    /** Raw values, because head unit ROMs often claim a different version in their settings screen. */
    fun lines(): List<Pair<String, String>> = listOf(
        "SDK_INT" to "${Build.VERSION.SDK_INT} (reports Android ${Build.VERSION.RELEASE})",
        "Model" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
        "Build" to Build.FINGERPRINT,
        "Gain effects in ROM" to effects(),
    )

    private fun effects(): String {
        val all = allEffects() ?: return "could not be listed"
        fun has(type: java.util.UUID) = if (all.any { it.type == type }) "yes" else "NO"
        return "DynamicsProcessing ${has(AudioEffect.EFFECT_TYPE_DYNAMICS_PROCESSING)}, " +
            "LoudnessEnhancer ${has(AudioEffect.EFFECT_TYPE_LOUDNESS_ENHANCER)}"
    }

    fun allEffects(): Array<AudioEffect.Descriptor>? = runCatching { AudioEffect.queryEffects() }.getOrNull()
}
