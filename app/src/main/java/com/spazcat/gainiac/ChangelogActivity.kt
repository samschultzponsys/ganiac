package com.spazcat.gainiac

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import com.spazcat.gainiac.update.UpdateStatus
import com.spazcat.gainiac.update.Updater

/** Release notes and in-app updates. Opened from the version number. */
@Suppress("UseSwitchCompatOrMaterialCode")
class ChangelogActivity : Activity() {
    private val updater get() = (application as GainiacApp).updater
    private val onUpdate: () -> Unit = { render() }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_changelog)
        val prefs = Prefs(this)
        findViewById<Button>(R.id.back).setOnClickListener { finish() }
        findViewById<TextView>(R.id.changelog_text).text = plain(assets.open("CHANGELOG.md").bufferedReader().readText())
        findViewById<TextView>(R.id.key_warning).show(!BuildConfig.PERMANENT_KEY)
        findViewById<Switch>(R.id.auto_check).apply {
            isChecked = prefs.autoCheckUpdates
            setOnCheckedChangeListener { _, on -> prefs.autoCheckUpdates = on }
        }
        findViewById<Button>(R.id.update_button).setOnClickListener {
            if (updater.available == null) updater.check() else if (mayInstall()) updater.install()
        }
    }

    override fun onStart() {
        super.onStart()
        updater.observe(onUpdate)
        updater.autoCheck(Updater.WHEN_LOOKING_MS) // Never show an old answer to someone who came to look.
    }

    override fun onStop() {
        updater.stopObserving(onUpdate)
        super.onStop()
    }

    private fun render() {
        val release = updater.available
        val status = updater.status
        findViewById<TextView>(R.id.update_status).text = when (status) {
            UpdateStatus.Checking -> getString(R.string.update_checking)
            is UpdateStatus.Downloading -> getString(R.string.update_downloading, status.percent)
            UpdateStatus.Installing -> getString(R.string.update_installing)
            is UpdateStatus.Failed -> status.message
            UpdateStatus.UpToDate -> getString(R.string.update_none, BuildConfig.VERSION_NAME)
            UpdateStatus.Idle, UpdateStatus.Available ->
                if (release != null) getString(R.string.update_available, release.version.toString()) else getString(R.string.version_installed, BuildConfig.VERSION_NAME)
        }
        findViewById<Button>(R.id.update_button).apply {
            isEnabled = status !is UpdateStatus.Checking && status !is UpdateStatus.Downloading && status !is UpdateStatus.Installing
            text = if (release != null) getString(R.string.update_now, release.version.toString()) else getString(R.string.update_check)
        }
        findViewById<TextView>(R.id.new_notes).apply {
            show(release != null)
            text = release?.let { getString(R.string.new_in, it.version.toString()) + "\n\n" + plain(it.notes) }
        }
    }

    /** Android needs a one-time "allow from this source". Some head units have no screen for it. */
    private fun mayInstall(): Boolean {
        if (packageManager.canRequestPackageInstalls()) return true
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        } catch (_: ActivityNotFoundException) {
            updater.installFailed(getString(R.string.install_permission_missing))
        }
        return false
    }

    private fun plain(markdown: String) = markdown.trim()
        .replace(Regex("""(?m)^#+\s*"""), "")
        .replace(Regex("""(?m)^[-*]\s+"""), "•  ")
        .replace("**", "").replace("`", "")
}
