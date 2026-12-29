package com.spazcat.gainiac

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import com.spazcat.gainiac.calibrate.Step
import kotlin.math.roundToInt

/** Explains each calibration step and offers the same choices as the pop-up. */
class CalibrationActivity : Activity() {
    private val controller get() = (application as GainiacApp).calibration
    private val onChange: () -> Unit = { render() }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_calibration)
        click(R.id.cal_back) { finish() }
        click(R.id.cal_start) { controller.start() }
        click(R.id.cal_allow) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
        click(R.id.cal_minus) { controller.nudge(-1) }
        click(R.id.cal_plus) { controller.nudge(1) }
        click(R.id.cal_accept) { controller.accept() }
        click(R.id.cal_again) { controller.again() }
        click(R.id.cal_skip) { controller.skip() }
        click(R.id.cal_cut) { controller.calibrator?.let { controller.cutAll(it.suggestedCut()) } }
        click(R.id.cal_finish) { controller.finish(); finish() }
        click(R.id.cal_cancel) { controller.cancel() }
    }

    override fun onStart() {
        super.onStart()
        controller.observe(onChange)
        controller.screenOpen = true
    }

    override fun onStop() {
        controller.stopObserving(onChange)
        controller.screenOpen = false
        super.onStop()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) = render()

    private fun render() {
        val c = controller.calibrator
        val step = c?.step
        val first = c?.reference == null
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        view(R.id.cal_intro).show(c == null)
        view(R.id.cal_running).show(c != null)
        view(R.id.cal_allow).show(!granted)
        text(R.id.cal_permission).setText(if (granted) R.string.cal_permission_granted else R.string.cal_permission_why)
        if (c == null) return

        text(R.id.cal_title).text = when (step) {
            is Step.Listening -> getString(R.string.cal_listening, step.app.label)
            is Step.Confirm -> getString(R.string.cal_question)
            is Step.RestoreVolume -> getString(R.string.cal_restore_title, step.index)
            else -> getString(if (first) R.string.cal_open_first else R.string.cal_open_next)
        }
        text(R.id.cal_text).text = when (step) {
            is Step.Listening -> getString(if (step.progress > 0) R.string.cal_listening_text else R.string.cal_settling_text)
            is Step.Confirm -> when {
                first -> getString(R.string.cal_confirm_reference, step.app.label)
                step.levelDb == null || c.reference?.levelDb == null -> getString(R.string.cal_confirm_ear, step.app.label)
                step.uneven -> getString(R.string.cal_confirm_uneven, step.app.label)
                else -> getString(R.string.cal_confirm_match, step.app.label, c.reference!!.app.label)
            }
            is Step.RestoreVolume -> getString(R.string.cal_restore_text, step.app.label, formatDb(step.gainDb))
            else -> getString(if (first) R.string.cal_open_first_text else R.string.cal_open_next_text)
        }
        findViewById<ProgressBar>(R.id.cal_progress).apply {
            show(step is Step.Listening)
            val value = (step as? Step.Listening)?.progress ?: 0f
            isIndeterminate = value == 0f
            progress = (value * 100).roundToInt()
        }
        text(R.id.cal_level).apply {
            show(step is Step.Listening || step is Step.Confirm)
            text = controller.liveDb?.let { getString(R.string.cal_level, "%.0f".format(it)) } ?: getString(R.string.cal_level_none)
        }
        val asking = step is Step.Confirm
        view(R.id.cal_gain_row).show(asking && !first)
        (step as? Step.Confirm)?.let { text(R.id.cal_gain).text = formatDb(it.gainDb) }
        view(R.id.cal_accept).show(asking)
        view(R.id.cal_again).show(asking)
        view(R.id.cal_skip).show(asking || step is Step.Listening)

        text(R.id.cal_results).text = c.results.withIndex().joinToString("\n") { (i, r) ->
            getString(if (i == 0) R.string.cal_result_reference else R.string.cal_result, r.app.label, formatDb(r.gainDb))
        }.ifEmpty { getString(R.string.cal_no_results) }
        val cut = c.suggestedCut()
        view(R.id.cal_cut_card).show(cut > 0 && step == Step.Waiting)
        findViewById<Button>(R.id.cal_cut).text = getString(R.string.cal_cut, cut)
        // Finishing with the knob still turned up would make the last app jump in loudness.
        view(R.id.cal_finish).isEnabled = c.results.isNotEmpty() && step !is Step.RestoreVolume
    }

    private fun click(id: Int, action: () -> Unit) = findViewById<Button>(id).setOnClickListener { action() }
    private fun view(id: Int) = findViewById<View>(id)
    private fun text(id: Int) = findViewById<TextView>(id)
}
