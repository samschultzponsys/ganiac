package com.spazcat.gainiac

import android.content.Intent
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spazcat.gainiac.Screen.app
import com.spazcat.gainiac.Screen.main
import com.spazcat.gainiac.Screen.press
import com.spazcat.gainiac.Screen.see
import com.spazcat.gainiac.Screen.shell
import com.spazcat.gainiac.Screen.shot
import com.spazcat.gainiac.Screen.waitFor
import com.spazcat.gainiac.calibrate.Step
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Walks through the wizard with two apps that differ by 9 dB. */
@RunWith(AndroidJUnit4::class)
class MatchOnDeviceTest {
    private val audio = app.getSystemService(AudioManager::class.java)
    private val matcher get() = app.matching.matcher
    private fun volume(index: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
    private fun show(screen: Class<*>) = app.startActivity(Intent(app, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    @Test
    fun wizardMatchesTwoApps() {
        for (pkg in listOf(LOUD, QUIET)) {
            shell("am force-stop $pkg")
            shell("pm grant $pkg android.permission.RECORD_AUDIO")
        }
        main { app.engine.state.controls.keys.forEach(app.engine::remove) }
        waitFor("a clean start") { app.engine.state.controls.isEmpty() }
        val high = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 3 / 4
        volume(high)

        show(MainActivity::class.java)
        see("Make your apps equally loud")
        shot("5-welcome")
        press("Start")
        see("Which apps do you use?")
        waitFor("the app list") { Screen.texts().size > 6 }
        if (!Screen.has("Loud app")) press("Show all apps")
        // The list can be longer than the screen, so press through the view itself.
        press("Loud app")
        press("Quiet app")
        shot("5-wizard-choose")
        press("Next")
        see("Which app should the others match?")
        shot("5-wizard-baseline")
        press("Loud app")
        see("Play something in Loud app")
        shot("5-wizard-open")

        press("Open Loud app")
        waitFor("a reading of the loud app", 40) { ((matcher?.step as? Step.Listening)?.progress ?: 0f) > 0.2f }
        shot("6-wizard-listening-popup")
        volume(high / 2) // turning the volume halfway through must not matter
        waitFor("the volume question", 60) { matcher?.step is Step.Volume }
        shot("6-wizard-volume-popup")
        show(MatchActivity::class.java)
        see("Is the volume right?")
        shot("6-wizard-volume")
        // The same intent the button on the pop-up sends.
        main { app.startService(Intent(app, GainService::class.java).setAction(GainService.ACTION_VOLUME_OK)) }
        waitFor("the next app") { matcher?.step == Step.Open(com.spazcat.gainiac.calibrate.MatchApp(QUIET, "Quiet app")) }
        assertEquals("Gainiac must not touch the volume", high / 2, audio.getStreamVolume(AudioManager.STREAM_MUSIC))

        shell("am force-stop $LOUD")
        show(MatchActivity::class.java)
        press("Open Quiet app")
        waitFor("the quiet app to be done", 80) { matcher?.step == Step.Done }
        shot("7-wizard-done-popup")
        val gains = matcher!!.gains.toMap()
        File(Screen.out, "match-report.txt").writeText("heard ${matcher!!.heard}\ngains $gains\n")
        assertEquals("${matcher!!.heard}", mapOf(LOUD to 0, QUIET to 9), gains)
        volume(high)

        show(MatchActivity::class.java)
        see("Your apps are matched")
        see("Made louder")
        see("The others match this one")
        see("The volume has changed since you set it. To compare fairly, turn it back to ${high / 2} (it is now $high).")
        shot("8-wizard-result")
        waitFor("saving") { Prefs(app).settings.apps.mapValues { it.value.gainDb } == gains && Prefs(app).settings.apps.values.all { it.enabled } }

        // Fine-tuning from the pop-up over the other app, with the intents its buttons send.
        press("Listen")
        waitFor("the check") { app.matching.checking != null }
        shot("8-wizard-check-popup")
        val checked = app.matching.checking!!.key
        main { app.startService(Intent(app, GainService::class.java).setAction(GainService.ACTION_LOUDER)) }
        waitFor("louder") { matcher!!.gains.getValue(checked) == gains.getValue(checked) + 1 }
        main { app.startService(Intent(app, GainService::class.java).setAction(GainService.ACTION_QUIETER)) }
        waitFor("quieter") { matcher!!.gains.getValue(checked) == gains.getValue(checked) }
        show(MatchActivity::class.java)
        press("Done")

        // Cancelling a second round puts the levels back.
        show(MatchActivity::class.java)
        press("Next")
        press("Quiet app")
        waitFor("a second round") { matcher != null && app.engine.state.controls.values.all { it.gainDb == 0 } }
        press("Cancel")
        waitFor("the levels to come back") { app.engine.state.controls.mapValues { it.value.gainDb } == gains }
        for (pkg in listOf(LOUD, QUIET)) shell("am force-stop $pkg")
        Thread.sleep(1000) // let the last save reach the disk
    }

    private companion object {
        const val LOUD = "com.spazcat.gainiac.tone"
        const val QUIET = "com.spazcat.gainiac.tone.quiet"
    }
}
