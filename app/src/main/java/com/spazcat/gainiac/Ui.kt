package com.spazcat.gainiac

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.TextView
import android.widget.Toast

fun View.show(visible: Boolean) {
    visibility = if (visible) View.VISIBLE else View.GONE
}

/** Copies the text of a view, such as an adb command, when it is tapped. */
fun Activity.copyOnTap(id: Int) = findViewById<TextView>(id).setOnClickListener {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", (it as TextView).text))
    Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
}

class InstalledApp(val app: String, val label: String, val icon: Drawable, val media: Boolean)

object AppNames {
    private val labels = mutableMapOf<String, String>()

    /** The app's name, or its package name when it is not installed here. Main thread only. */
    fun label(context: Context, app: String): String = labels[app] ?: try {
        val manager = context.packageManager
        manager.getApplicationLabel(manager.getApplicationInfo(app, 0)).toString().also { labels[app] = it }
    } catch (_: PackageManager.NameNotFoundException) {
        app
    }

    /** Everything with an icon in the launcher, except this app. Slow on a head unit: call off the main thread. */
    fun installed(context: Context): List<InstalledApp> {
        val manager = context.packageManager
        return listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
            .flatMap { manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }.filter { it.packageName != context.packageName }
            .map { InstalledApp(it.packageName, it.loadLabel(manager).toString(), it.loadIcon(manager), isMedia(it)) }
            .sortedBy { it.label.lowercase() }
    }

    /** Many apps do not say what they are, so well-known names help. This only decides what is listed first. */
    private fun isMedia(app: ApplicationInfo) =
        app.category == ApplicationInfo.CATEGORY_AUDIO || app.category == ApplicationInfo.CATEGORY_VIDEO ||
            MEDIA_NAMES.any { it in app.packageName.lowercase() }

    private val MEDIA_NAMES = listOf(
        "emby", "youtube", "music", "video", "spotify", "plex", "jellyfin", "netflix", "tidal", "deezer", "pandora", "audible",
        "podcast", "radio", "vlc", "kodi", "player", "twitch", "hulu", "disney", "iheart", "tunein", "soundcloud",
    )

    fun icon(context: Context, app: String): Drawable = try {
        context.packageManager.getApplicationIcon(app)
    } catch (_: PackageManager.NameNotFoundException) {
        context.packageManager.defaultActivityIcon
    }
}
