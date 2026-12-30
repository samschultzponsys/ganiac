package com.spazcat.gainiac

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.spazcat.gainiac.calibrate.MatchApp
import com.spazcat.gainiac.calibrate.MatchPrompt
import com.spazcat.gainiac.calibrate.Matcher
import com.spazcat.gainiac.calibrate.Step
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** The wizard: choose apps, play something in each, done. Shows one page at a time. */
class MatchActivity : Activity() {
    private val app get() = application as GainiacApp
    private val controller get() = app.matching
    private val onChange: () -> Unit = { render() }

    private var installed: List<InstalledApp>? = null
    private val chosen = linkedSetOf<String>()
    private var showAll = false
    private var askedToListen = false // the user pressed Next and still has to allow measuring
    private var resultFor: Matcher? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_match)
        val state = app.engine.state
        chosen += savedInstanceState?.getStringArrayList(KEY_CHOSEN) ?: (state.controls.keys + state.sessions.map { it.app })
        showAll = savedInstanceState?.getBoolean(KEY_ALL) ?: false
        askedToListen = savedInstanceState?.getBoolean(KEY_ASKED) ?: false

        click(R.id.back) { finish() }
        click(R.id.match_show_all) { showAll = true; fillChoices() }
        click(R.id.match_next) { next() }
        click(R.id.match_allow) { allow() }
        click(R.id.match_by_ear) { begin(byEar = true) }
        click(R.id.match_open_app) { (controller.matcher?.step as? Step.Open)?.let { open(it.app) } }
        click(R.id.match_skip) { controller.skip() }
        click(R.id.match_cancel) { controller.cancel() }
        click(R.id.match_finish) { controller.finish(); finish() }
        click(R.id.match_undo) { controller.cancel(); finish() }
        click(R.id.match_again) { controller.finish() }
        thread {
            val apps = AppNames.installed(this)
            runOnUiThread {
                if (!isDestroyed) {
                    installed = apps
                    chosen.retainAll(apps.mapTo(mutableSetOf()) { it.app })
                    fillChoices()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(KEY_CHOSEN, ArrayList(chosen))
        outState.putBoolean(KEY_ALL, showAll)
        outState.putBoolean(KEY_ASKED, askedToListen)
    }

    override fun onStart() {
        super.onStart()
        controller.screenOpen = true
        controller.observe(onChange)
        // Back from Android's settings with measuring allowed: carry on.
        if (askedToListen && mayListen()) begin(byEar = false)
    }

    override fun onStop() {
        controller.stopObserving(onChange)
        controller.screenOpen = false
        super.onStop()
    }

    // ---- page 1: which apps ----

    private fun fillChoices() {
        val apps = installed ?: return
        view(R.id.match_loading).show(false)
        val list = findViewById<LinearLayout>(R.id.match_choices)
        list.removeAllViews()
        val likely = apps.filter { it.media || it.app in chosen }
        val shown = if (showAll || likely.isEmpty()) apps else likely
        for (entry in shown.sortedBy { it.app !in chosen }) {
            val row = layoutInflater.inflate(R.layout.row_choice, list, false)
            row.findViewById<ImageView>(R.id.app_icon).setImageDrawable(entry.icon)
            row.findViewById<CheckBox>(R.id.choice).apply {
                text = entry.label
                isChecked = entry.app in chosen
                setOnCheckedChangeListener { _, on ->
                    if (on) chosen += entry.app else chosen -= entry.app
                    renderNext()
                }
            }
            list.addView(row)
        }
        view(R.id.match_show_all).show(shown.size < apps.size)
        renderNext()
    }

    private fun renderNext() {
        view(R.id.match_next).isEnabled = chosen.size > 1
        view(R.id.match_need_two).show(chosen.size < 2)
    }

    private fun next() {
        askedToListen = true
        if (mayListen()) begin(byEar = false) else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), ASK)
    }

    private fun begin(byEar: Boolean) {
        askedToListen = false
        GainService.setActive(this, true)
        controller.start(installed.orEmpty().filter { it.app in chosen }.map { MatchApp(it.app, it.label) }.ifEmpty { return }, byEar)
    }

    // ---- page 2: only if measuring was refused ----

    private fun mayListen() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (code == ASK && mayListen() && askedToListen) begin(byEar = false) else render()
    }

    private fun allow() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), ASK)
        } else {
            // Android no longer asks after two refusals.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    // ---- drawing ----

    private fun render() {
        val matcher = controller.matcher
        val step = matcher?.step
        view(R.id.page_choose).show(matcher == null && !askedToListen)
        view(R.id.page_permission).show(matcher == null && askedToListen && !mayListen())
        view(R.id.page_listen).show(step is Step.Open || step is Step.Listening)
        view(R.id.page_result).show(step == Step.Done)
        if (matcher == null) return
        if (step == Step.Done) renderResult(matcher) else renderListen(matcher)
    }

    private fun renderListen(matcher: Matcher) {
        val step = matcher.step
        val current = (step as? Step.Open)?.app ?: (step as? Step.Listening)?.app ?: return
        text(R.id.match_count).text = getString(R.string.match_count, matcher.heard.size + 1, matcher.apps.size)
        findViewById<ImageView>(R.id.match_icon).setImageDrawable(AppNames.icon(this, current.key))
        val listening = step as? Step.Listening
        text(R.id.match_title).text = getString(if (listening != null) R.string.match_listening else R.string.match_open_title, current.label)
        text(R.id.match_text).setText(if (listening != null) R.string.match_keep_playing else R.string.match_open_text)
        val permitted = app.engine.state.run { !running || dumpGranted }
        text(R.id.match_trouble).apply {
            show(listening == null && (controller.trouble != null || !permitted))
            text = if (!permitted) getString(R.string.match_trouble_permission)
            else MatchPrompt.troubleText(this@MatchActivity, controller, current).let { (title, what) -> "$title. $what" }
        }
        findViewById<Button>(R.id.match_open_app).apply {
            show(listening == null)
            text = getString(R.string.match_open, current.label)
        }
        findViewById<ProgressBar>(R.id.match_progress).apply {
            show(listening != null)
            isIndeterminate = listening?.progress == 0f
            progress = ((listening?.progress ?: 0f) * 100).roundToInt()
        }
        text(R.id.match_finished).apply {
            show(matcher.heard.isNotEmpty())
            text = matcher.apps.filter { it.key in matcher.heard }.joinToString("\n") { "✓  ${it.label}" }
        }
    }

    private fun renderResult(matcher: Matcher) {
        val list = findViewById<LinearLayout>(R.id.match_results)
        if (resultFor !== matcher) {
            resultFor = matcher
            list.removeAllViews()
            for (item in matcher.apps) {
                val row = layoutInflater.inflate(R.layout.row_result, list, false)
                row.tag = item.key
                row.findViewById<ImageView>(R.id.app_icon).setImageDrawable(AppNames.icon(this, item.key))
                row.findViewById<TextView>(R.id.app_name).text = item.label
                row.findViewById<Button>(R.id.app_down).setOnClickListener { controller.nudge(item.key, -1) }
                row.findViewById<Button>(R.id.app_up).setOnClickListener { controller.nudge(item.key, 1) }
                row.findViewById<Button>(R.id.app_listen).setOnClickListener { open(item) }
                list.addView(row)
            }
        }
        val measured = matcher.heard.values.count { it != null }
        text(R.id.match_result_title).setText(if (measured > 1) R.string.match_done_title else R.string.match_ear_title)
        text(R.id.match_result_text).setText(if (measured > 1) R.string.match_done_text else R.string.match_ear_text)
        for (item in matcher.apps) {
            val row = list.findViewWithTag<View>(item.key)
            val gain = matcher.gains.getValue(item.key)
            row.findViewById<TextView>(R.id.app_gain).text = formatDb(gain)
            row.findViewById<TextView>(R.id.app_state).setText(
                when {
                    matcher.heard[item.key] == null && gain == 0 -> R.string.match_not_measured
                    gain > 0 -> R.string.match_up
                    gain < 0 -> R.string.match_down
                    else -> R.string.match_same
                },
            )
        }
    }

    private fun open(item: MatchApp) {
        if (!controller.open(item)) Toast.makeText(this, getString(R.string.match_cannot_open, item.label), Toast.LENGTH_LONG).show()
    }

    private fun click(id: Int, action: () -> Unit) = findViewById<Button>(id).setOnClickListener { action() }
    private fun view(id: Int) = findViewById<View>(id)
    private fun text(id: Int) = findViewById<TextView>(id)

    private companion object {
        const val ASK = 1
        const val KEY_CHOSEN = "chosen"
        const val KEY_ALL = "all"
        const val KEY_ASKED = "asked"
    }
}
