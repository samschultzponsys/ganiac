package com.spazcat.gainiac

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.Switch
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

@Suppress("UseSwitchCompatOrMaterialCode")
class SettingsActivity : PinHostActivity() {
    private val pin by lazy { Pin(this) }
    private val engine get() = (application as GainiacApp).engine

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val prefs = Prefs(this)
        click(R.id.back) { finish() }
        findViewById<Switch>(R.id.boot_switch).apply {
            isChecked = prefs.startOnBoot
            // The switch only moves once the PIN was right.
            setOnClickListener {
                val on = isChecked
                isChecked = !on
                withPin(!on && pin.toTurnOff) {
                    isChecked = on
                    prefs.startOnBoot = on
                    KeepAliveJob.update(context)
                }
            }
        }
        click(R.id.pin_set) {
            withPin(pin.isSet) { newPin { renderPin() } }
        }
        click(R.id.pin_remove) {
            withPin(true) {
                pin.remove()
                renderPin()
            }
        }
        pinSwitch(R.id.pin_open, { pin.toOpen }) { pin.toOpen = it }
        pinSwitch(R.id.pin_off, { pin.toTurnOff }) { pin.toTurnOff = it }
        renderPin()
        click(R.id.theme) { chooseTheme(prefs) }
        click(R.id.updates) { startActivity(Intent(this, ChangelogActivity::class.java)) }
        click(R.id.diagnostics) { startActivity(Intent(this, DiagnosticsActivity::class.java)) }
        click(R.id.export_settings) { export() }
        click(R.id.import_settings) { pickFile() }
    }

    private fun pinSwitch(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) = findViewById<Switch>(id).setOnClickListener { view ->
        val on = (view as Switch).isChecked
        view.isChecked = get()
        withPin(!on) {
            set(on)
            renderPin()
        }
    }

    private fun renderPin() {
        findViewById<Switch>(R.id.pin_open).apply { isEnabled = pin.isSet; isChecked = pin.toOpen }
        findViewById<Switch>(R.id.pin_off).apply { isEnabled = pin.isSet; isChecked = pin.toTurnOff }
        findViewById<Button>(R.id.pin_set).setText(if (pin.isSet) R.string.pin_change else R.string.pin_set)
        findViewById<Button>(R.id.pin_remove).show(pin.isSet)
    }

    private fun export() {
        val json = SettingsFile(engine.state.controls, engine.state.kind).toJson()
        inBackground {
            getString(R.string.export_done, LogExporter.write(applicationContext, SettingsFile.NAME, "application/json", json))
        }
    }

    private fun pickFile() {
        try {
            // Many file pickers do not recognise .json, so show every file.
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_FILE)
        } catch (_: ActivityNotFoundException) {
            // Some head units have no file picker. A file copied over with adb still works.
            val file = File(getExternalFilesDir(null), SettingsFile.NAME)
            if (file.exists()) load(Uri.fromFile(file)) else tell(getString(R.string.import_no_picker, file.path))
        }
    }

    @Deprecated("The replacement needs AndroidX")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == PICK_FILE && result == RESULT_OK) data?.data?.let(::load)
    }

    private fun load(uri: Uri) = inBackground {
        val bytes = (contentResolver.openInputStream(uri) ?: throw IOException("cannot open the file")).use { input ->
            ByteArray(MAX_FILE).let { it.copyOf(input.readFully(it)) }
        }
        val settings = SettingsFile.parse(bytes.decodeToString())
        engine.replaceAll(settings)
        getString(R.string.import_done, settings.apps.size)
    }

    private fun java.io.InputStream.readFully(into: ByteArray): Int {
        var size = 0
        while (size < into.size) {
            val n = read(into, size, into.size - size)
            if (n < 0) break
            size += n
        }
        return size
    }

    /** Runs [work] off the main thread and shows the message it returns, or why it failed. */
    private fun inBackground(work: () -> String) = thread {
        val message = try {
            work()
        } catch (e: Exception) {
            AppLog.add("Settings file", e)
            e.message ?: e.javaClass.simpleName
        }
        runOnUiThread { tell(message) }
    }

    private fun tell(message: String) {
        if (!isFinishing && !isDestroyed) AlertDialog.Builder(this).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
    }

    private fun chooseTheme(prefs: Prefs) {
        AlertDialog.Builder(this)
            .setTitle(R.string.theme)
            .setSingleChoiceItems(Prefs.Theme.entries.map { getString(it.label) }.toTypedArray(), prefs.theme.ordinal) { dialog, which ->
                dialog.dismiss()
                prefs.theme = Prefs.Theme.entries[which]
                // Start from a fresh main screen, so every open screen gets the new theme.
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }
            .show()
    }

    private fun click(id: Int, action: () -> Unit) = findViewById<Button>(id).setOnClickListener { action() }

    private companion object {
        const val PICK_FILE = 1
        const val MAX_FILE = 256 * 1024
    }
}
