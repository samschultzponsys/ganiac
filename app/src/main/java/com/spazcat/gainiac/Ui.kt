package com.spazcat.gainiac

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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

object AppNames {
    private val labels = mutableMapOf<String, String>()

    /** The app's name, or its package name when it is not installed here. Main thread only. */
    fun label(context: Context, app: String): String = labels[app] ?: try {
        val manager = context.packageManager
        manager.getApplicationLabel(manager.getApplicationInfo(app, 0)).toString().also { labels[app] = it }
    } catch (_: PackageManager.NameNotFoundException) {
        app
    }

    fun icon(context: Context, app: String): Drawable = try {
        context.packageManager.getApplicationIcon(app)
    } catch (_: PackageManager.NameNotFoundException) {
        context.packageManager.defaultActivityIcon
    }
}
