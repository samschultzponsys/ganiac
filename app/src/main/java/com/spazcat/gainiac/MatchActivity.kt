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

/** The wizard: choose apps, choose the baseline, play something in each, done. Shows one page at a time. */
class MatchActivity : Activity() {
    private val app get() = application as GainiacApp
    private val controller get() = app.matching
    private val onChange: () -> Unit = { render() }

    private var installed: List<InstalledApp>? = null
    private val chosen = linkedSetOf<String>()
    private var showAll = false
    private var page = Page.CHOOSE // only while nothing is running yet
    private var byEar = false

    private enum class Page { CHOOSE, PERMISSION, BASELINE }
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
        page = Page.entries[savedInstanceState?.getInt(KEY_PAGE) ?: 0]
        byEar = savedInstanceState?.getBoolean(KEY_BY_EAR) ?: false

        click(R.id.back) { finish() }
        click(R.id.match_show_all) { showAll = true; fillChoices() }
        click(R.id.match_next) { next() }
        click(R.id.match_allow) { allow() }
        click(R.id.match_by_ear) { byEar = true; go(Page.BASELINE) }
        click(R.id.match_baseline_back) { go(Page.CHOOSE) }
        click(R.id.match_volume_ok) { controller.acceptVolume() }
        click(R.id.match_volume_open) { controller.matcher?.let { open(it.baseline) } }
        click(R.id.match_open_app) { (controller.matcher?.step as? Step.Open)?.let { open(it.app) } }
        click(R.id.match_skip) { controller.skip() }
        click(R.id.match_cancel) { page = Page.CHOOSE; controller.cancel() }
        click(R.id.match_volume_cancel) { page = Page.CHOOSE; controller.cancel() }
        click(R.id.match_finish) { controller.finish(); finish() }
        click(R.id.match_undo) { controller.cancel(); finish() }
        click(R.id.match_again) { page = Page.CHOOSE; controller.finish() }
        thread {
            val apps = AppNames.installed(this)
            runOnUiThread {
                if (!isDestroyed) {
                    installed = apps
                    chosen.retainAll(apps.mapTo(mutableSetOf()) { it.app })
                    fillChoices()
                    render()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(KEY_CHOSEN, ArrayList(chosen))
        outState.putBoolean(KEY_ALL, showAll)
        outState.putInt(KEY_PAGE, page.ordinal)
        outState.putBoolean(KEY_BY_EAR, byEar)
    }

    override fun onStart() {
        super.onStart()
        controller.screenOpen = true
        controller.observe(onChange)
        // Back from Android's settings with measuring allowed: carry on.
        if (page == Page.PERMISSION && mayListen()) go(Page.BASELINE)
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
        byEar = false
        if (mayListen()) go(Page.BASELINE) else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), ASK)
    }

    private fun go(to: Page) {
        page = to
        render()
    }

    private fun chosenApps() = installed.orEmpty().filter { it.app in chosen }

    // ---- page 2: only if measuring was refused ----

    private fun mayListen() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (code == ASK) go(if (mayListen()) Page.BASELINE else Page.PERMISSION)
    }

    private fun allow() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), ASK)
        } else {
            // Android no longer asks after two refusals.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    // ---- page 3: the baseline ----

    private fun fillBaselines() {
        val list = findViewById<LinearLayout>(R.id.match_baselines)
        val apps = chosenApps()
        if (list.tag == apps.map { it.app }) return
        list.tag = apps.map { it.app }
        list.removeAllViews()
        for (entry in apps) {
            val row = layoutInflater.inflate(R.layout.row_pick, list, false)
            row.findViewById<ImageView>(R.id.app_icon).setImageDrawable(entry.icon)
            row.findViewById<TextView>(R.id.app_name).text = entry.label
            row.setBackgroundResource(R.drawable.row)
            row.isClickable = true
            row.setOnClickListener { begin(entry) }
            (row.layoutParams as LinearLayout.LayoutParams).topMargin = (8 * resources.displayMetrics.density).roundToInt()
            list.addView(row)
        }
    }

    private fun begin(baseline: InstalledApp) {
        GainService.setActive(this, true)
        controller.start(chosenApps().map { MatchApp(it.app, it.label) }, MatchApp(baseline.app, baseline.label), byEar)
    }

    // ---- drawing ----

    private fun render() {
        val matcher = controller.matcher
        val step = matcher?.step
        view(R.id.page_choose).show(matcher == null && page == Page.CHOOSE)
        view(R.id.page_permission).show(matcher == null && page == Page.PERMISSION)
        view(R.id.page_baseline).show(matcher == null && page == Page.BASELINE)
        view(R.id.page_volume).show(step is Step.Volume)
        view(R.id.page_listen).show(step is Step.Open || step is Step.Listening)
        view(R.id.page_result).show(step == Step.Done)
        if (matcher == null) return if (page == Page.BASELINE) fillBaselines() else Unit
        when (step) {
            is Step.Volume -> text(R.id.match_volume_text).text = getString(R.string.match_volume_text, step.app.label)
            Step.Done -> renderResult(matcher)
            else -> renderListen(matcher)
        }
    }

    private fun renderListen(matcher: Matcher) {
        val step = matcher.step
        val current = (step as? Step.Open)?.app ?: (step as? Step.Listening)?.app ?: return
        text(R.id.match_count).text = getString(R.string.match_count, matcher.heard.size + 1, matcher.apps.size)
        findViewById<ImageView>(R.id.match_icon).setImageDrawable(AppNames.icon(this, current.key))
        val listening = step as? Step.Listening
        text(R.id.match_title).text = getString(if (listening != null) R.string.match_listening else R.string.match_open_title, current.label)
        val isBaseline = current == matcher.baseline
        text(R.id.match_text).setText(
            when {
                isBaseline && listening != null -> R.string.match_baseline_playing
                isBaseline -> R.string.match_baseline_open
                listening != null -> R.string.match_keep_playing
                else -> R.string.match_open_text
            },
        )
        view(R.id.match_skip).show(!isBaseline)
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
                // The baseline is what the others are compared to, so it stays put.
                if (item == matcher.baseline) for (id in listOf(R.id.app_down, R.id.app_up, R.id.app_gain)) row.findViewById<View>(id).visibility = View.INVISIBLE
                row.findViewById<Button>(R.id.app_listen).setOnClickListener { open(item) }
                list.addView(row)
            }
        }
        val measured = matcher.heard.values.count { it != null }
        text(R.id.match_result_title).setText(if (measured > 1) R.string.match_done_title else R.string.match_ear_title)
        text(R.id.match_result_text).text = getString(if (measured > 1) R.string.match_done_text else R.string.match_ear_text, matcher.baseline.label)
        val notes = listOfNotNull(
            controller.volumeMoved?.let { (liked, now) -> getString(R.string.match_volume_moved, liked, now) },
            matcher.squashed().takeIf { it.isNotEmpty() }?.let { apps -> getString(R.string.match_squashed, apps.joinToString { it.label }) },
        )
        text(R.id.match_notes).apply {
            show(notes.isNotEmpty())
            text = notes.joinToString("\n\n")
        }
        for (item in matcher.apps) {
            val row = list.findViewWithTag<View>(item.key)
            val gain = matcher.gains.getValue(item.key)
            row.findViewById<TextView>(R.id.app_gain).text = formatDb(gain)
            row.findViewById<TextView>(R.id.app_state).setText(
                when {
                    item == matcher.baseline -> R.string.match_is_baseline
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
        const val KEY_PAGE = "page"
        const val KEY_BY_EAR = "byEar"
    }
}
