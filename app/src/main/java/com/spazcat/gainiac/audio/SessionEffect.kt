package com.spazcat.gainiac.audio

import android.media.audiofx.AudioEffect
import android.os.Handler
import com.spazcat.gainiac.AppLog
import kotlin.math.abs

data class EffectStatus(
    val kind: EffectKind,
    val attached: Boolean,
    val enabled: Boolean,
    val hasControl: Boolean,
    val targetDb: Int,
    /** What the audio system says the gain is, or null if it could not be read. */
    val reportedDb: Float?,
    val lastError: String?,
)

/** Keeps one effect on one session, with smooth gain changes. Use only on [handler]'s thread. */
class SessionEffect(
    val sessionId: Int,
    val owner: String,
    val kind: EffectKind,
    private val handler: Handler,
    private val onChange: () -> Unit,
) {
    private var effect: GainEffect? = null
    private var currentDb = 0f
    private var targetDb = 0
    private var whenRamped: (() -> Unit)? = null
    private var lastError: String? = null
    private val step = Runnable { rampStep() }

    /** Attaches if needed, re-enables if something switched us off, and ramps to [db]. */
    fun apply(db: Int) {
        whenRamped = null
        targetDb = db.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        if (effect != null) verify()
        if (effect == null) attach()
        handler.removeCallbacks(step)
        rampStep()
    }

    private fun attach() {
        guard("attach") {
            val created = GainEffect.create(kind, sessionId)
            effect = created
            currentDb = 0f
            // Listeners arrive on whichever looper created the effect, so hop to ours explicitly.
            created.fx.setControlStatusListener { _, granted ->
                handler.post {
                    if (effect !== created) return@post
                    AppLog.add("Session $sessionId: control ${if (granted) "regained" else "lost to another app"}")
                    if (granted) apply(targetDb)
                    onChange()
                }
            }
            created.fx.setEnableStatusListener { _, enabled ->
                handler.post {
                    if (effect !== created) return@post
                    AppLog.add("Session $sessionId: effect ${if (enabled) "enabled" else "disabled"} by the system or another app")
                    onChange()
                }
            }
            created.setGain(0f)
            enable(created)
            lastError = null
            AppLog.add("Session $sessionId ($owner): attached ${kind.label}, control=${created.fx.hasControl()}, enabled=${created.fx.enabled}")
        }
    }

    private fun enable(e: GainEffect) {
        val status = e.fx.setEnabled(true)
        check(status == AudioEffect.SUCCESS) { "setEnabled returned error $status" }
    }

    /** Finds effects that died with the audio server, or that were turned off behind our back. */
    private fun verify() {
        guard("check") {
            val e = effect ?: return
            e.readGain()
            if (e.fx.hasControl() && !e.fx.enabled) enable(e)
        }
    }

    private fun rampStep() {
        val e = effect ?: return finishRamp()
        val left = targetDb - currentDb
        currentDb = if (abs(left) <= STEP_DB) targetDb.toFloat() else currentDb + if (left > 0) STEP_DB else -STEP_DB
        if (e.hasControl()) guard("set gain") { e.setGain(currentDb) }
        if (effect != null && currentDb != targetDb.toFloat()) {
            handler.postDelayed(step, STEP_MS)
        } else {
            finishRamp()
        }
    }

    private fun finishRamp() {
        whenRamped?.also { whenRamped = null }?.invoke()
        onChange()
    }

    /** Ramps back to 0 dB, then releases, so turning off a cut never causes a sudden jump. */
    fun fadeOut(done: () -> Unit) {
        handler.removeCallbacks(step)
        targetDb = 0
        whenRamped = { release(); done() }
        rampStep()
    }

    fun release() {
        handler.removeCallbacks(step)
        whenRamped = null
        val e = effect ?: return
        effect = null
        try {
            e.fx.setControlStatusListener(null)
            e.fx.setEnableStatusListener(null)
            e.fx.release()
        } catch (x: RuntimeException) {
            AppLog.add("Session $sessionId: release failed", x)
        }
        AppLog.add("Session $sessionId ($owner): effect released")
    }

    fun status(): EffectStatus {
        val e = effect
        return EffectStatus(
            kind = kind,
            attached = e != null,
            enabled = e != null && runCatching { e.fx.enabled }.getOrDefault(false),
            hasControl = e != null && e.hasControl(),
            targetDb = targetDb,
            reportedDb = e?.let { runCatching { it.readGain() }.getOrNull() },
            lastError = lastError,
        )
    }

    private fun GainEffect.hasControl() = runCatching { fx.hasControl() }.getOrDefault(false)

    /** Platform effect calls fail in many ways. Any failure drops the effect; the next rescan retries. */
    private inline fun guard(what: String, block: () -> Unit) {
        try {
            block()
        } catch (x: RuntimeException) {
            release()
            lastError = "$what: ${x.javaClass.simpleName}: ${x.message}"
            AppLog.add("Session $sessionId ($owner): $what failed", x)
        }
    }

    private companion object {
        const val STEP_DB = 0.5f
        const val STEP_MS = 20L
    }
}
