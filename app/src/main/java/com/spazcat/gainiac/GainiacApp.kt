package com.spazcat.gainiac

import android.app.Application
import com.spazcat.gainiac.audio.GainEngine
import com.spazcat.gainiac.calibrate.MatchController
import com.spazcat.gainiac.update.Updater

class GainiacApp : Application() {
    val engine by lazy { GainEngine(this) }
    val pinLock by lazy { PinLock(this) }
    val matching by lazy { MatchController(this, engine) }
    val updater by lazy { Updater(this) }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(pinLock)
        AppLog.init(this)
        AppLog.add("Gainiac ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) process started")
    }
}
