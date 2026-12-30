package com.spazcat.gainiac

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spazcat.gainiac.Screen.app
import com.spazcat.gainiac.Screen.press
import com.spazcat.gainiac.Screen.see
import com.spazcat.gainiac.Screen.shot
import com.spazcat.gainiac.Screen.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PinOnDeviceTest {
    private fun show(screen: Class<*>) = app.startActivity(Intent(app, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    private fun type(pin: String) {
        pin.forEach { press(it.toString()) }
        press("OK")
    }

    @After fun removePin() = Pin(app).remove()

    @Test
    fun pinGuardsOpeningAndTurningOff() {
        Pin(app).remove()
        show(SettingsActivity::class.java)
        press("Set a PIN")
        see("Choose a PIN")
        shot("p-1-set")
        type("2580")
        see("Enter it again")
        type("2581")
        see("The two PINs were different. Start again.")
        type("2580"); type("2580")
        waitFor("the PIN to be set") { Pin(app).isSet }
        press("Ask for the PIN to open Gainiac")
        waitFor("the setting") { Pin(app).toOpen }
        assertTrue(Pin(app).toTurnOff)
        shot("p-2-settings")

        // Away for longer than the grace period.
        Screen.shell("input keyevent HOME")
        Thread.sleep(31_000)
        show(MainActivity::class.java)
        see("Enter your PIN")
        shot("p-3-locked")
        assertFalse("nothing behind the lock may show", Screen.has("Settings"))
        type("1111")
        see("That is not the PIN.")
        type("2580")
        see("Settings")

        // Turning off asks again, and going back changes nothing.
        press("Gainiac on or off")
        see("Enter your PIN")
        press("Back")
        see("Settings")
        assertTrue(Prefs(app).active)
        press("Gainiac on or off")
        type("2580")
        waitFor("off") { !Prefs(app).active && !app.engine.state.running }
        press("Gainiac on or off")
        waitFor("on again") { Prefs(app).active && app.engine.state.running }

        // Guessing gets slow.
        val pin = Pin(app)
        repeat(5) { assertFalse(pin.check("0000")) }
        assertTrue(pin.waitSeconds() in 1..30)
        assertFalse("blocked even with the right PIN", pin.check("2580"))
        pin.remove()
        assertEquals(false, pin.toOpen || pin.toTurnOff)
        GainService.start(app)
        Thread.sleep(1000)
    }
}
