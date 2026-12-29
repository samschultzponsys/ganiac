package com.spazcat.gainiac

import android.app.Application
import com.spazcat.gainiac.audio.GainEngine
import com.spazcat.gainiac.calibrate.CalibrationController
import com.spazcat.gainiac.update.Updater

class GainiacApp : Application() {
    val engine by lazy { GainEngine(this) }
    val calibration by lazy { CalibrationController(this, engine) }
    val updater by lazy { Updater(this) }

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        AppLog.add("Gainiac ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) process started")
    }
}
