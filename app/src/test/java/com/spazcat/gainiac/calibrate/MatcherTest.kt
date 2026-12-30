package com.spazcat.gainiac.calibrate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatcherTest {
    private val music = MatchApp("music", "Music")
    private val emby = MatchApp("emby", "Emby")
    private val tube = MatchApp("tube", "Tube")
    private val set = mutableMapOf<String, Int>()
    private var now = 0L

    private fun matcher(vararg apps: MatchApp) = Matcher(apps.toList()) { app, gain -> set[app.key] = gain }

    private fun Matcher.play(seconds: Int, app: MatchApp?, rms: Float? = -20f, peak: Float = -12f, also: MatchApp? = null) = repeat(seconds * 4) {
        now += 250
        tick(now, setOfNotNull(app?.key, also?.key), rms?.let { Reading(it, peak) })
    }

    @Test fun `loud apps go down and quiet apps go up`() {
        val m = matcher(music, emby, tube)
        m.play(30, music, -16f)
        assertEquals(Step.Open(emby), m.step)
        m.play(30, emby, -28f)
        m.play(30, tube, -21f)
        assertEquals(Step.Done, m.step)
        assertEquals(mapOf("music" to -6, "emby" to 6, "tube" to -1), m.gains.toMap())
        assertEquals(m.gains.toMap(), set)
    }

    @Test fun `differences stay exact when the middle falls between two steps`() {
        val m = matcher(music, emby)
        m.play(30, music, -27.01f)
        m.play(30, emby, -36.01f)
        assertEquals(9, m.gains.getValue("emby") - m.gains.getValue("music"))
    }

    @Test fun `apps can be opened in any order`() {
        val m = matcher(music, emby)
        m.play(30, emby, -28f)
        assertEquals(Step.Open(music), m.step)
        m.play(30, music, -20f)
        assertEquals(Step.Done, m.step)
        assertEquals(4, m.gains["emby"])
    }

    @Test fun `ignores apps that were not chosen and apps already measured`() {
        val m = matcher(music, emby)
        m.play(30, tube)
        assertEquals(Step.Open(music), m.step)
        m.play(30, music)
        m.play(30, music)
        assertEquals(Step.Open(emby), m.step)
        m.play(30, emby, -30f, also = music)
        assertEquals(Step.Done, m.step)
    }

    @Test fun `waits as long as the user needs`() {
        val m = matcher(music, emby)
        m.play(900, null, null)
        assertEquals(Step.Open(music), m.step)
    }

    @Test fun `ignores a short blip and starts over after the app stops`() {
        val m = matcher(music, emby)
        m.play(2, music)
        m.play(5, null, null)
        assertEquals(Step.Open(music), m.step)
        m.play(12, music, -50f)
        assertTrue(m.step is Step.Listening)
        m.play(9, null, null)
        assertEquals(Step.Open(music), m.step)
        m.play(30, music, -20f)
        assertEquals(-20f, m.heard.getValue("music")!!.rmsDb, 0.1f)
    }

    @Test fun `a pause between songs does not restart the reading`() {
        val m = matcher(music, emby)
        m.play(12, music)
        m.play(5, null, null)
        m.play(14, music)
        assertEquals(Step.Open(emby), m.step)
    }

    @Test fun `an app that cannot be measured is left for the ear`() {
        val m = matcher(music, emby, tube)
        m.play(30, music, null)
        assertNull(m.heard.getValue("music"))
        m.play(30, emby, -30f)
        m.play(30, tube, -20f)
        assertEquals(mapOf("music" to 0, "emby" to 5, "tube" to -5), m.gains.toMap())
    }

    @Test fun `silence is not a level`() {
        val m = matcher(music, emby)
        m.play(30, music, -90f)
        assertTrue("music" in m.heard && m.heard["music"] == null)
    }

    @Test fun `skipping everything goes straight to setting by ear`() {
        val m = matcher(music, emby)
        repeat(2) { m.skip() }
        assertEquals(Step.Done, m.step)
        assertEquals(mapOf("music" to 0, "emby" to 0), m.gains.toMap())
        m.nudge("emby", 1)
        assertEquals(1, set["emby"])
    }

    @Test fun `boosts less when peaks would be squashed`() {
        val m = matcher(music, emby)
        m.play(30, music, -10f, -2f)
        m.play(30, emby, -30f, -4f) // 26 dB between average and peak, like a film
        assertEquals(-11, m.gains["music"])
        assertEquals(9, m.gains["emby"])
    }

    @Test fun `gain stays in range`() {
        val m = matcher(music, emby)
        repeat(2) { m.skip() }
        repeat(50) { m.nudge("emby", 1) }
        assertEquals(20, m.gains["emby"])
        m.nudge("nothing", 1)
    }
}
