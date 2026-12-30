package com.spazcat.gainiac

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import com.spazcat.gainiac.audio.AppControl
import kotlin.concurrent.thread

/** Adds an app before it has ever played anything. */
class AppPickerActivity : Activity() {
    private class Entry(val app: String, val label: String, val icon: Drawable)

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_picker)
        findViewById<Button>(R.id.back).setOnClickListener { finish() }
        val engine = (application as GainiacApp).engine
        val known = engine.state.controls.keys + packageName
        thread {
            // Loading icons is slow on a head unit, so keep it off the main thread.
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = packageManager.queryIntentActivities(launcher, 0).map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }.filter { it.packageName !in known }
                .map { Entry(it.packageName, it.loadLabel(packageManager).toString(), it.loadIcon(packageManager)) }
                .sortedBy { it.label.lowercase() }
            runOnUiThread { if (!isDestroyed) fill(apps) }
        }
    }

    private fun fill(apps: List<Entry>) {
        findViewById<View>(R.id.loading).show(false)
        findViewById<ListView>(R.id.picker_list).apply {
            adapter = object : BaseAdapter() {
                override fun getCount() = apps.size
                override fun getItem(position: Int) = apps[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, reused: View?, parent: ViewGroup): View {
                    val row = reused ?: layoutInflater.inflate(R.layout.row_pick, parent, false)
                    row.findViewById<TextView>(R.id.app_name).text = apps[position].label
                    row.findViewById<ImageView>(R.id.app_icon).setImageDrawable(apps[position].icon)
                    return row
                }
            }
            setOnItemClickListener { _, _, position, _ ->
                (application as GainiacApp).engine.setControl(apps[position].app, AppControl(true, 0))
                finish()
            }
        }
    }
}
