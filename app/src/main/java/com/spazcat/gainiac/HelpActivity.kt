package com.spazcat.gainiac

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.widget.Button

/** How to use the app. Opened from the question mark on the main screen. */
class HelpActivity : Activity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyTheme(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_help)
        findViewById<Button>(R.id.back).setOnClickListener { finish() }
    }
}
