package com.spazcat.gainiac

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.spazcat.gainiac.audio.AppControl
import com.spazcat.gainiac.audio.EngineState
import com.spazcat.gainiac.audio.MAX_GAIN_DB
import com.spazcat.gainiac.audio.MIN_GAIN_DB

/** One row per app, with its gain and switch, plus the master switch. */
@Suppress("UseSwitchCompatOrMaterialCode") // No AppCompat dependency on purpose.
class MainActivity : PinHostActivity() {
    private val app get() = application as GainiacApp
    private val engine get() = app.engine

    private val onState: (EngineState) -> Unit = { render(it) }
    private val onUpdate: () -> Unit = { renderVersion() }
    private val rows = linkedMapOf<String, View>()
    private var binding = false // true while the code, not the user, moves a switch

    private val list by lazy { findViewById<LinearLayout>(R.id.app_list) }
    private val master by lazy { findViewById<Switch>(R.id.master_switch) }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        master.setOnClickListener {
            if (master.isChecked) return@setOnClickListener setActive(true)
            // It only moves once the user confirms.
            master.isChecked = true
            if (Pin(this).toTurnOff) withPin(true) { setActive(false) } else confirmTurnOff()
        }
        open(R.id.help, HelpActivity::class.java)
        open(R.id.settings, SettingsActivity::class.java)
        open(R.id.add_app, AppPickerActivity::class.java)
        open(R.id.match, MatchActivity::class.java)
        open(R.id.match_start, MatchActivity::class.java)
        open(R.id.version, ChangelogActivity::class.java)
        copyOnTap(R.id.dump_command)
        copyOnTap(R.id.battery_command)
        findViewById<View>(R.id.battery_allow).setOnClickListener { askToKeepRunning() }

        if (savedInstanceState == null) {
            GainService.start(this)
            app.updater.autoCheck()
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        engine.observe(onState)
        app.updater.observe(onUpdate)
        engine.requestRescan() // Picks up a DUMP grant made while we were in the background.
        val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        findViewById<View>(R.id.battery_card).show(!exempt)
    }

    override fun onStop() {
        engine.stopObserving(onState)
        app.updater.stopObserving(onUpdate)
        super.onStop()
    }

    /** Android's own yes or no pop-up. Some head units cut it out, so fall back to the list, then to adb. */
    private fun askToKeepRunning() {
        for (intent in listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        )) {
            try {
                return startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                AppLog.add("No screen for ${intent.action}")
            } catch (e: SecurityException) {
                AppLog.add("Not allowed to open ${intent.action}", e)
            }
        }
        findViewById<View>(R.id.battery_allow).show(false)
        findViewById<View>(R.id.battery_manual).show(true)
    }

    private fun setActive(on: Boolean) {
        GainService.setActive(this, on)
        render(engine.state)
    }

    private fun confirmTurnOff() {
        AlertDialog.Builder(this)
            .setTitle(R.string.turn_off_title)
            .setMessage(R.string.turn_off_text)
            .setPositiveButton(R.string.turn_off) { _, _ -> setActive(false) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun render(state: EngineState) {
        val on = Prefs(this).active
        master.isChecked = on
        findViewById<View>(R.id.off_note).show(!on)
        // New users get the wizard offered in full. After that it is one button.
        findViewById<View>(R.id.welcome).show(state.controls.isEmpty())
        findViewById<View>(R.id.match).show(state.controls.isNotEmpty())
        findViewById<View>(R.id.dump_missing).show(state.running && !state.dumpGranted)
        findViewById<TextView>(R.id.scan_error).apply {
            show(state.errors.isNotEmpty())
            text = state.errors.joinToString("\n")
        }

        // The apps you set up, then anything else that is playing.
        val apps = (state.controls.keys + state.sessions.map { it.app }).distinct()
            .sortedWith(compareBy({ it !in state.controls }, { AppNames.label(this, it).lowercase() }))
        if (apps != rows.keys.toList()) {
            rows.clear()
            list.removeAllViews()
            for (key in apps) rows[key] = createRow(key).also(list::addView)
        }
        findViewById<View>(R.id.no_apps).show(apps.isEmpty())
        rows.forEach { (key, row) -> bind(row, key, state) }
    }

    private fun createRow(key: String): View {
        val row = layoutInflater.inflate(R.layout.row_app, list, false)
        val name = AppNames.label(this, key)
        row.findViewById<TextView>(R.id.app_name).text = name
        row.findViewById<ImageView>(R.id.app_icon).setImageDrawable(AppNames.icon(this, key))
        row.findViewById<View>(R.id.app_info).setOnClickListener { offerRemove(key, name) }
        row.findViewById<Button>(R.id.app_down).setOnClickListener { nudge(key, -1) }
        row.findViewById<Button>(R.id.app_up).setOnClickListener { nudge(key, 1) }
        row.findViewById<Switch>(R.id.app_switch).apply {
            contentDescription = getString(R.string.app_switch, name)
            setOnCheckedChangeListener { _, on -> if (!binding) change(key) { it.copy(enabled = on) } }
        }
        return row
    }

    private fun bind(row: View, key: String, state: EngineState) {
        val control = state.controls[key]
        val sessions = state.sessions.filter { it.app == key }
        binding = true
        row.findViewById<Switch>(R.id.app_switch).isChecked = control?.enabled == true
        binding = false
        row.findViewById<TextView>(R.id.app_gain).apply {
            text = formatDb(control?.gainDb ?: 0)
            alpha = if (control?.enabled == true) 1f else 0.5f
        }
        val error = sessions.firstNotNullOfOrNull { it.effect?.lastError }
        row.findViewById<TextView>(R.id.app_state).text = when {
            control?.enabled == true && error != null -> getString(R.string.state_error, error)
            sessions.any { it.active } -> getString(
                if (sessions.any { it.effect?.enabled == true }) R.string.state_playing_on else R.string.state_playing,
            )
            control == null -> getString(R.string.state_new)
            else -> getString(R.string.state_idle)
        }
    }

    private fun change(key: String, edit: (AppControl) -> AppControl) =
        engine.setControl(key, edit(engine.state.controls[key] ?: AppControl()))

    /** Changing the level also switches the app on: otherwise the buttons would seem broken. */
    private fun nudge(key: String, by: Int) = change(key) {
        AppControl(true, (it.gainDb + by).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB))
    }

    private fun offerRemove(key: String, name: String) {
        if (key !in engine.state.controls) return
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.remove_title, name))
            .setMessage(R.string.remove_text)
            .setPositiveButton(R.string.remove) { _, _ -> engine.remove(key) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderVersion() {
        val update = app.updater.available != null
        findViewById<TextView>(R.id.version).apply {
            text = getString(R.string.version, BuildConfig.VERSION_NAME)
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (update) R.drawable.update_dot else 0, 0)
            contentDescription = getString(if (update) R.string.version_update_description else R.string.version_description, BuildConfig.VERSION_NAME)
        }
    }

    private fun open(id: Int, screen: Class<out Activity>) =
        findViewById<View>(id).setOnClickListener { startActivity(Intent(this, screen)) }
}
