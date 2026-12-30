package com.spazcat.gainiac

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView

/** A number pad with large keys. Checks the PIN, or sets a new one by asking for it twice. */
class PinActivity : Activity() {
    private val pin by lazy { Pin(this) }
    private val mode get() = intent.getStringExtra(MODE)
    private var typed = ""
    private var first: String? = null // while setting: what was typed the first time

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pin)
        typed = savedInstanceState?.getString("typed").orEmpty()
        first = savedInstanceState?.getString("first")
        val keys = findViewById<ViewGroup>(R.id.pin_keys)
        for (r in 0 until keys.childCount) {
            val row = keys.getChildAt(r) as ViewGroup
            for (i in 0 until row.childCount) (row.getChildAt(i) as Button).apply {
                if (id != R.id.pin_delete && id != R.id.pin_ok) setOnClickListener { if (typed.length < Pin.MAX_LENGTH) show(typed + text) }
            }
        }
        findViewById<Button>(R.id.pin_delete).setOnClickListener { show(typed.dropLast(1)) }
        findViewById<Button>(R.id.pin_ok).setOnClickListener { enter() }
        findViewById<Button>(R.id.back).setOnClickListener { leave() }
        findViewById<TextView>(R.id.pin_note).show(mode == SET)
        title()
        show(typed)
    }

    override fun onStart() {
        super.onStart()
        if (mode == OPEN && (application as GainiacApp).pinLock.isUnlocked) finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("typed", typed)
        outState.putString("first", first)
    }

    @Deprecated("The replacement needs AndroidX")
    override fun onBackPressed() = leave()

    /** Going back must not reveal the screen behind the lock. */
    private fun leave() {
        if (mode == OPEN) moveTaskToBack(true) else finish()
    }

    private fun title() = findViewById<TextView>(R.id.pin_title).setText(
        when {
            mode != SET -> R.string.pin_enter
            first == null -> R.string.pin_new
            else -> R.string.pin_repeat
        },
    )

    private fun show(value: String) {
        typed = value
        findViewById<TextView>(R.id.pin_dots).text = "●".repeat(value.length)
        findViewById<Button>(R.id.pin_ok).isEnabled = value.length >= Pin.MIN_LENGTH
        if (value.isNotEmpty()) error("")
    }

    private fun error(message: String) {
        findViewById<TextView>(R.id.pin_error).text = message
    }

    private fun enter() {
        val value = typed
        show("")
        when {
            mode != SET -> when {
                pin.check(value) -> done()
                pin.waitSeconds() > 0 -> error(getString(R.string.pin_wait, pin.waitSeconds()))
                else -> error(getString(R.string.pin_wrong))
            }
            first == null -> {
                first = value
                title()
            }
            first == value -> {
                pin.set(value)
                done()
            }
            else -> {
                first = null
                title()
                error(getString(R.string.pin_different))
            }
        }
    }

    private fun done() {
        (application as GainiacApp).pinLock.unlock()
        setResult(RESULT_OK)
        finish()
    }

    companion object {
        private const val MODE = "mode"
        const val OPEN = "open"
        const val CHECK = "check"
        const val SET = "set"

        fun intent(context: Context, mode: String): Intent = Intent(context, PinActivity::class.java).putExtra(MODE, mode)
    }
}
