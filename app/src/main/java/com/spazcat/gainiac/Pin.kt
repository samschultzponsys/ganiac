package com.spazcat.gainiac

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Stores the PIN as a salted hash and slows down guessing. */
class Pin(context: Context) {
    private val store = context.getSharedPreferences("pin", Context.MODE_PRIVATE)

    val isSet get() = store.contains("hash")

    /** Ask before any screen opens. */
    var toOpen: Boolean
        get() = isSet && store.getBoolean("toOpen", false)
        set(value) = store.edit().putBoolean("toOpen", value).apply()

    /** Ask before Gainiac can be turned off or kept from starting. */
    var toTurnOff: Boolean
        get() = isSet && store.getBoolean("toTurnOff", true)
        set(value) = store.edit().putBoolean("toTurnOff", value).apply()

    fun set(pin: String) {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        store.edit().putString("salt", encode(salt)).putString("hash", encode(hash(pin, salt))).putInt("wrong", 0).apply()
    }

    fun remove() = store.edit().clear().apply()

    /** Seconds left before another try is allowed. */
    fun waitSeconds(): Int {
        val left = store.getLong("blockedUntil", 0) - System.currentTimeMillis()
        // A clock that jumped, which is common on head units, must not lock anyone out for long.
        return if (left in 1..BLOCK_MS) ((left + 999) / 1000).toInt() else 0
    }

    fun check(pin: String): Boolean {
        if (waitSeconds() > 0) return false
        val salt = Base64.decode(store.getString("salt", ""), Base64.NO_WRAP)
        val right = MessageDigest.isEqual(hash(pin, salt), Base64.decode(store.getString("hash", ""), Base64.NO_WRAP))
        val wrong = if (right) 0 else store.getInt("wrong", 0) + 1
        store.edit().putInt("wrong", wrong).apply {
            if (wrong > 0 && wrong % FREE_TRIES == 0) putLong("blockedUntil", System.currentTimeMillis() + BLOCK_MS)
        }.apply()
        return right
    }

    private fun hash(pin: String, salt: ByteArray) =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 20_000, 256)).encoded

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    companion object {
        const val MIN_LENGTH = 4
        const val MAX_LENGTH = 8
        private const val FREE_TRIES = 5
        private const val BLOCK_MS = 30_000L
    }
}

/** Puts the PIN screen in front of every other screen when "ask to open" is on. */
class PinLock(private val app: GainiacApp) : Application.ActivityLifecycleCallbacks {
    private var unlocked = false
    private var visible = 0
    private var leftAt = 0L

    val isUnlocked get() = !Pin(app).toOpen || unlocked

    fun unlock() {
        unlocked = true
        leftAt = SystemClock.elapsedRealtime()
    }

    override fun onActivityStarted(activity: Activity) {
        if (activity is PinActivity) return
        // Matching means switching between apps, so do not ask every time.
        val away = visible == 0 && app.matching.matcher == null && SystemClock.elapsedRealtime() - leftAt > GRACE_MS
        visible++
        if (away) unlocked = false
        if (!isUnlocked) {
            activity.startActivity(PinActivity.intent(activity, PinActivity.OPEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity is PinActivity) return
        if (--visible == 0) leftAt = SystemClock.elapsedRealtime()
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    private companion object { const val GRACE_MS = 30_000L }
}

/** A screen where some actions need the PIN. */
abstract class PinHostActivity : Activity() {
    private var afterPin: (() -> Unit)? = null

    /** Runs [action] once the right PIN was entered, or at once when [needed] is false. */
    protected fun withPin(needed: Boolean, action: () -> Unit) {
        if (!needed) return action()
        afterPin = action
        askPin(PinActivity.CHECK)
    }

    protected fun newPin(done: () -> Unit) {
        afterPin = done
        askPin(PinActivity.SET)
    }

    @Suppress("DEPRECATION")
    private fun askPin(mode: String) = startActivityForResult(PinActivity.intent(this, mode), ASK_PIN)

    @Deprecated("The replacement needs AndroidX")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request != ASK_PIN) return
        val action = afterPin
        afterPin = null
        if (result == RESULT_OK) action?.invoke()
    }

    private companion object { const val ASK_PIN = 100 }
}
