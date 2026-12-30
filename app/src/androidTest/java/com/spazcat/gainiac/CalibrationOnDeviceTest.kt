package com.spazcat.gainiac

import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.spazcat.gainiac.audio.AppControl
import com.spazcat.gainiac.calibrate.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Calibrates two apps that differ by 9 dB, with those apps on screen and Gainiac in the background. */
@RunWith(AndroidJUnit4::class)
class CalibrationOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as GainiacApp
    private val audio = app.getSystemService(AudioManager::class.java)
    private val out = File(app.getExternalFilesDir(null), "results").apply { mkdirs() }
    private val report = StringBuilder()

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private fun screenshot(name: String) {
        SystemClock.sleep(1000)
        instrumentation.uiAutomation.takeScreenshot()?.let { shot ->
            File(out, "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun note(line: String) {
        report.append(line).append('\n')
        File(out, "calibration-report.txt").writeText(report.toString())
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 90_000
        while (!check()) {
            assertTrue("timed out waiting for $what; step=${step()}\n$report\n${AppLog.text()}", SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(100)
        }
    }

    private fun step() = app.calibration.calibrator?.step
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun play(pkg: String) = shell("am start -n $pkg/com.spazcat.gainiac.tone.ToneActivity")
    private fun volume(index: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)

    private fun confirm(pkg: String): Step.Confirm {
        waitFor("the question about $pkg") { (step() as? Step.Confirm)?.app?.key == pkg }
        return step() as Step.Confirm
    }

    @Test
    fun matchesTwoApps() {
        for (pkg in listOf(LOUD, QUIET)) {
            shell("am force-stop $pkg")
            shell("pm grant $pkg android.permission.RECORD_AUDIO")
        }
        val high = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 3 / 4
        val low = high / 2
        volume(high)
        app.startActivity(Intent(app, CalibrationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        screenshot("5-calibration-intro")
        main { GainService.start(app) }
        waitFor("the engine") { app.engine.state.running && app.engine.state.dumpGranted }
        main { app.calibration.start() }

        play(LOUD)
        waitFor("a reading") { ((step() as? Step.Listening)?.levelDb ?: 0f) != 0f }
        volume(low) // like someone finding the right volume: the reading has to start again and not be skewed
        val first = confirm(LOUD)
        note("loud at low volume: ${first.levelDb}")
        screenshot("6-calibration-prompt-reference")
        main { app.calibration.again() }
        volume(high)
        val again = confirm(LOUD)
        note("loud at high volume: ${again.levelDb}")
        assertEquals("the volume knob must not change the reading", first.levelDb!!, again.levelDb!!, 0.5f)
        main { app.calibration.accept() }

        shell("am force-stop $LOUD")
        play(QUIET)
        val quiet = confirm(QUIET)
        note("quiet: ${quiet.levelDb}, suggested ${quiet.gainDb} dB")
        screenshot("7-calibration-prompt-match")
        assertEquals(9, quiet.gainDb)
        // The same intent the +1 button on the pop-up sends.
        main { app.startService(Intent(app, GainService::class.java).setAction(GainService.ACTION_CAL_UP)) }
        waitFor("+1") { (step() as? Step.Confirm)?.gainDb == 10 }
        app.startActivity(Intent(app, CalibrationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        screenshot("8-calibration-confirm")
        main { app.calibration.nudge(-1); app.calibration.accept(); app.calibration.finish() }

        waitFor("saved levels") { Prefs(app).settings.apps.let { it[LOUD] == AppControl(true, 0) && it[QUIET] == AppControl(true, 9) } }
        waitFor("the level to be in use") { app.engine.state.controls[QUIET].let { it != null && it.enabled && it.gainDb == 9 } }

        // Cancelling puts back the saved level, whatever was being tried.
        main { app.calibration.start() }
        waitFor("a second round") { step() is Step.Listening }
        main { app.calibration.cancel() }
        waitFor("the level to be restored") { app.engine.state.controls[QUIET].let { it != null && it.enabled && it.gainDb == 9 } }
        note("saved: ${Prefs(app).settings.apps}")
        for (pkg in listOf(LOUD, QUIET)) shell("am force-stop $pkg")
    }

    private companion object {
        const val LOUD = "com.spazcat.gainiac.tone"
        const val QUIET = "com.spazcat.gainiac.tone.quiet"
    }
}
