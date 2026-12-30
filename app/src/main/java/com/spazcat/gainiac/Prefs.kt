package com.spazcat.gainiac

import android.app.Activity
import android.content.Context
import android.content.res.Configuration

/** App preferences and the saved gain of each app. */
class Prefs(context: Context) {
    private val store = context.getSharedPreferences("gainiac", Context.MODE_PRIVATE)

    enum class Theme(val label: Int) { SYSTEM(R.string.theme_system), DARK(R.string.theme_dark), LIGHT(R.string.theme_light) }

    var theme: Theme
        get() = Theme.entries.getOrElse(store.getInt("theme", 0)) { Theme.SYSTEM }
        set(value) = store.edit().putInt("theme", value.ordinal).apply()

    var autoCheckUpdates: Boolean
        get() = store.getBoolean("autoCheckUpdates", true)
        set(value) = store.edit().putBoolean("autoCheckUpdates", value).apply()

    var lastUpdateCheck: Long
        get() = store.getLong("lastUpdateCheck", 0)
        set(value) = store.edit().putLong("lastUpdateCheck", value).apply()

    /** The master switch. While off, nothing runs in the background. */
    var active: Boolean
        get() = store.getBoolean("active", true)
        set(value) = store.edit().putBoolean("active", value).apply()

    var startOnBoot: Boolean
        get() = store.getBoolean("startOnBoot", true)
        set(value) = store.edit().putBoolean("startOnBoot", value).apply()

    /** Each app's level and switch, plus the effect type. */
    var settings: SettingsFile
        get() = store.getString("settings", null)?.let { runCatching { SettingsFile.parse(it) }.getOrNull() } ?: SettingsFile(emptyMap())
        set(value) = store.edit().putString("settings", value.toJson()).apply()

    /** The version we last told the user about, so each update is announced once. */
    var announcedVersion: String?
        get() = store.getString("announcedVersion", null)
        set(value) = store.edit().putString("announcedVersion", value).apply()

    /** The last release JSON GitHub sent, so the update dot survives a restart. */
    var cachedRelease: String?
        get() = store.getString("cachedRelease", null)
        set(value) = store.edit().putString("cachedRelease", value).apply()
}

/** Applies the chosen theme. Call from attachBaseContext, before any resources are used. */
fun Activity.applyTheme(base: Context) {
    val night = when (Prefs(base).theme) {
        Prefs.Theme.SYSTEM -> return
        Prefs.Theme.DARK -> Configuration.UI_MODE_NIGHT_YES
        Prefs.Theme.LIGHT -> Configuration.UI_MODE_NIGHT_NO
    }
    // Only the night bits: other fields stay undefined so rotation and folding still work.
    applyOverrideConfiguration(Configuration().apply { fontScale = 0f; uiMode = night })
}
