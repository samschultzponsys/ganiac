package com.spazcat.gainiac

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.spazcat.gainiac.audio.AppControl
import com.spazcat.gainiac.audio.EffectKind
import com.spazcat.gainiac.audio.EngineState
import com.spazcat.gainiac.audio.MIN_GAIN_DB
import com.spazcat.gainiac.audio.SessionRow
import kotlin.concurrent.thread

@Suppress("UseSwitchCompatOrMaterialCode") // No AppCompat dependency on purpose.
class MainActivity : Activity() {
    private val app get() = application as GainiacApp
    private val engine get() = app.engine

    private var selectedSession: Int? = null
    private var selectedApp: String? = null
    private var listed: List<Any?>? = null
    private var binding = false // true while the code, not the user, moves a control

    private val onState: (EngineState) -> Unit = { render(it) }
    private val onUpdate: () -> Unit = { renderVersion() }

    private val list by lazy { findViewById<LinearLayout>(R.id.session_list) }
    private val power by lazy { findViewById<Switch>(R.id.effect_switch) }
    private val slider by lazy { findViewById<SeekBar>(R.id.gain_slider) }
    private val loudness by lazy { findViewById<Switch>(R.id.loudness_switch) }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        selectedSession = savedInstanceState?.getInt(KEY_SESSION)?.takeIf { it > 0 }
        selectedApp = savedInstanceState?.getString(KEY_APP)

        text(R.id.device_info).text = DeviceInfo.lines().joinToString("\n") { (k, v) -> "$k: $v" }
        text(R.id.dump_command).setOnClickListener { copy(getString(R.string.dump_command)) }
        findViewById<Button>(R.id.rescan).setOnClickListener { engine.requestRescan() }
        findViewById<Button>(R.id.calibrate).setOnClickListener { startActivity(Intent(this, CalibrationActivity::class.java)) }
        findViewById<Button>(R.id.save_log).setOnClickListener { saveLog(it) }
        findViewById<Button>(R.id.theme).setOnClickListener { chooseTheme() }
        findViewById<Button>(R.id.start_stop).setOnClickListener {
            if (engine.state.running) GainService.stop(this) else GainService.start(this)
        }
        text(R.id.version).setOnClickListener { startActivity(Intent(this, ChangelogActivity::class.java)) }

        power.setOnCheckedChangeListener { _, on -> if (!binding) change { it.copy(enabled = on) } }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) setGain(progress + MIN_GAIN_DB)
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
        findViewById<Button>(R.id.gain_down).setOnClickListener { nudge(-1) }
        findViewById<Button>(R.id.gain_up).setOnClickListener { nudge(1) }
        loudness.setOnCheckedChangeListener { _, on ->
            if (!binding) engine.setKind(if (on) EffectKind.LOUDNESS else EffectKind.DYNAMICS)
        }

        if (savedInstanceState == null) {
            GainService.start(this)
            app.updater.autoCheck()
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SESSION, selectedSession ?: 0)
        outState.putString(KEY_APP, selectedApp)
    }

    override fun onStart() {
        super.onStart()
        engine.observe(onState)
        app.updater.observe(onUpdate)
        engine.requestRescan() // Picks up a DUMP grant made while we were in the background.
    }

    override fun onStop() {
        engine.stopObserving(onState)
        app.updater.stopObserving(onUpdate)
        super.onStop()
    }

    // ---- controls ----

    private fun change(edit: (AppControl) -> AppControl) {
        val key = selectedApp ?: return
        engine.setControl(key, edit(engine.state.controls[key] ?: AppControl()))
    }

    private fun setGain(db: Int) {
        text(R.id.gain_value).text = formatDb(db)
        change { it.copy(gainDb = db) }
    }

    private fun nudge(by: Int) {
        slider.progress = (slider.progress + by).coerceIn(0, slider.max)
        setGain(slider.progress + MIN_GAIN_DB)
    }

    // ---- drawing ----

    private fun render(state: EngineState) {
        // Follow the selected app when it moves to a new session.
        val selected = state.sessions.find { it.sessionId == selectedSession && it.app == selectedApp }
            ?: state.sessions.find { it.app == selectedApp }
        if (selected != null) selectedSession = selected.sessionId

        findViewById<Button>(R.id.start_stop).setText(if (state.running) R.string.stop else R.string.start)
        findViewById<View>(R.id.calibrate).isEnabled = state.running
        findViewById<View>(R.id.dump_missing).show(state.running && !state.dumpGranted)
        text(R.id.dump_state).setText(
            when {
                !state.running -> R.string.stopped
                state.dumpGranted -> R.string.dump_granted
                else -> R.string.dump_not_granted
            },
        )
        text(R.id.scan_error).apply {
            show(state.errors.isNotEmpty())
            text = state.errors.joinToString("\n")
        }
        renderSessions(state)
        renderControls(state, selected)
    }

    private fun renderSessions(state: EngineState) {
        val now = listOf(state.sessions.map { it.copy(effect = null) to (it.effect?.enabled == true) }, selectedSession, state.running)
        if (now == listed) return
        listed = now
        text(R.id.no_sessions).show(state.sessions.isEmpty())
        list.removeAllViews()
        for (s in state.sessions) {
            val row = layoutInflater.inflate(R.layout.row_session, list, false)
            row.findViewById<TextView>(R.id.row_title).text = s.label
            row.findViewById<TextView>(R.id.row_detail).text = listOfNotNull(
                getString(R.string.session_id, s.sessionId),
                s.app,
                s.output,
            ).joinToString("  ·  ")
            row.findViewById<TextView>(R.id.row_state).setText(
                if (s.effect?.enabled == true) R.string.row_effect_on else if (s.active) R.string.row_playing else R.string.row_idle,
            )
            row.isActivated = s.sessionId == selectedSession
            row.setOnClickListener {
                selectedSession = s.sessionId
                selectedApp = s.app
                render(engine.state)
            }
            list.addView(row)
        }
    }

    private fun renderControls(state: EngineState, selected: SessionRow?) {
        val control = state.controls[selectedApp] ?: AppControl()
        val usable = selected != null && state.running
        binding = true
        power.isEnabled = usable
        power.isChecked = control.enabled
        slider.isEnabled = usable
        // While a finger is on the slider it already shows the newest value.
        if (!slider.isPressed) {
            slider.progress = control.gainDb - MIN_GAIN_DB
            text(R.id.gain_value).text = formatDb(control.gainDb)
        }
        findViewById<View>(R.id.gain_up).isEnabled = usable
        findViewById<View>(R.id.gain_down).isEnabled = usable
        loudness.isChecked = state.kind == EffectKind.LOUDNESS
        binding = false

        text(R.id.selected_title).apply {
            text = selected?.label ?: getString(R.string.select_session)
            setTypeface(null, if (selected != null) Typeface.BOLD else Typeface.NORMAL)
        }
        text(R.id.selected_note).show(selected != null)
        val warn = selected?.output
        text(R.id.output_warning).apply {
            show(warn == "OFFLOAD" || warn == "DIRECT" || warn?.startsWith("MMAP") == true)
            text = getString(R.string.output_warning, warn)
        }
        text(R.id.effect_status).text = statusText(selected)
    }

    private fun statusText(row: SessionRow?): String {
        val e = row?.effect
        fun yes(b: Boolean) = getString(if (b) R.string.yes else R.string.no)
        return listOf(
            getString(R.string.status_attached, if (e?.attached == true) e.kind.label else yes(false)),
            getString(R.string.status_enabled, yes(e?.enabled == true)),
            getString(R.string.status_control, yes(e?.hasControl == true)),
            getString(R.string.status_reported, e?.reportedDb?.let { "%.1f dB".format(it) } ?: "–"),
            getString(R.string.status_error, e?.lastError ?: getString(R.string.none)),
        ).joinToString("\n")
    }

    private fun renderVersion() {
        text(R.id.version).apply {
            text = getString(R.string.version, BuildConfig.VERSION_NAME)
            val update = app.updater.available != null
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (update) R.drawable.update_dot else 0, 0)
            contentDescription = getString(if (update) R.string.version_update_description else R.string.version_description, BuildConfig.VERSION_NAME)
        }
    }

    // ---- actions ----

    private fun saveLog(button: View) {
        button.isEnabled = false
        val state = engine.state
        thread {
            val message = try {
                getString(R.string.log_saved, LogExporter.save(applicationContext, state))
            } catch (e: Exception) {
                AppLog.add("Save log failed", e)
                getString(R.string.log_failed, e.message)
            }
            runOnUiThread {
                button.isEnabled = true
                if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
                }
            }
        }
    }

    private fun chooseTheme() {
        val prefs = Prefs(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.theme)
            .setSingleChoiceItems(Prefs.Theme.entries.map { getString(it.label) }.toTypedArray(), prefs.theme.ordinal) { dialog, which ->
                dialog.dismiss()
                prefs.theme = Prefs.Theme.entries[which]
                recreate()
            }
            .show()
    }

    private fun copy(value: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", value))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun text(id: Int) = findViewById<TextView>(id)

    private companion object {
        const val KEY_SESSION = "session"
        const val KEY_APP = "app"
    }
}

fun View.show(visible: Boolean) {
    visibility = if (visible) View.VISIBLE else View.GONE
}
