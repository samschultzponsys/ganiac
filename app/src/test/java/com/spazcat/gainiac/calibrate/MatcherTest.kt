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

    private fun matcher(vararg apps: MatchApp, baseline: MatchApp = music, listen: Boolean = true) =
        Matcher(apps.toList(), baseline, listen) { app, gain -> set[app.key] = gain }

    private fun Matcher.play(seconds: Int, app: MatchApp?, rms: Float? = -20f, peak: Float = -12f, also: MatchApp? = null) = repeat(seconds * 4) {
        now += 250
        tick(now, setOfNotNull(app?.key, also?.key), rms?.let { Reading(it, peak) })
    }

    private fun Matcher.baseline(rms: Float = -20f) {
        play(30, baseline, rms)
        assertEquals(Step.Volume(baseline), step)
        acceptVolume()
    }

    @Test fun `the others go up or down to match the baseline`() {
        val m = matcher(emby, music, tube)
        assertEquals(Step.Open(music), m.step)
        m.baseline(-20f)
        assertEquals(Step.Open(emby), m.step)
        m.play(30, emby, -28f)
        m.play(30, tube, -16f)
        assertEquals(Step.Done, m.step)
        assertEquals(mapOf("music" to 0, "emby" to 8, "tube" to -4), m.gains.toMap())
        assertEquals(m.gains.toMap(), set)
    }

    @Test fun `the baseline comes first, whatever else is playing`() {
        val m = matcher(music, emby)
        m.play(30, emby)
        assertEquals(Step.Open(music), m.step)
    }

    @Test fun `waits for the user to accept the volume`() {
        val m = matcher(music, emby)
        m.play(30, music)
        m.play(300, emby)
        assertEquals(Step.Volume(music), m.step)
        m.acceptVolume()
        assertEquals(Step.Open(emby), m.step)
        m.acceptVolume() // a second tap does nothing
        assertEquals(Step.Open(emby), m.step)
    }

    @Test fun `after the baseline, apps can be opened in any order`() {
        val m = matcher(music, emby, tube)
        m.baseline()
        m.play(30, tube, -25f)
        assertEquals(Step.Open(emby), m.step)
        m.play(30, emby, -28f)
        assertEquals(mapOf("music" to 0, "emby" to 8, "tube" to 5), m.gains.toMap())
    }

    @Test fun `ignores apps that were not chosen and apps already measured`() {
        val m = matcher(music, emby)
        m.play(30, tube)
        assertEquals(Step.Open(music), m.step)
        m.baseline()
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
        assertEquals(Step.Volume(music), m.step)
    }

    @Test fun `an app that cannot be measured is left for the ear`() {
        val m = matcher(music, emby, tube)
        m.baseline()
        m.play(30, emby, null)
        assertNull(m.heard.getValue("emby"))
        m.play(30, tube, -30f)
        assertEquals(mapOf("music" to 0, "emby" to 0, "tube" to 10), m.gains.toMap())
    }

    @Test fun `without a baseline reading everything is left for the ear`() {
        val m = matcher(music, emby)
        m.play(30, music, -90f) // silence is not a level
        assertEquals(Step.Volume(music), m.step)
        m.acceptVolume()
        assertEquals(Step.Done, m.step)
        assertEquals(mapOf("music" to 0, "emby" to 0), m.gains.toMap())
    }

    @Test fun `by ear only asks for the volume`() {
        val m = matcher(music, emby, listen = false)
        assertEquals(Step.Volume(music), m.step)
        m.acceptVolume()
        assertEquals(Step.Done, m.step)
        m.nudge("emby", 1)
        assertEquals(1, set["emby"])
    }

    @Test fun `skipping an app moves on`() {
        val m = matcher(music, emby, tube)
        m.baseline()
        m.skip()
        assertEquals(Step.Open(tube), m.step)
        m.skip()
        assertEquals(Step.Done, m.step)
    }

    @Test fun `says when a boost will squash loud moments`() {
        val m = matcher(music, emby, tube)
        m.baseline(-14f)
        m.play(30, emby, -30f, -4f) // 26 dB between average and peak, like a film
        m.play(30, tube, -20f, -10f)
        assertEquals(16, m.gains["emby"])
        assertEquals(listOf(emby), m.squashed())
    }

    @Test fun `gain stays in range`() {
        val m = matcher(music, emby)
        m.baseline(-10f)
        m.play(30, emby, -50f, -45f)
        assertEquals(20, m.gains["emby"])
        m.nudge("emby", 1)
        assertEquals(20, m.gains["emby"])
        m.nudge("nothing", 1)
    }
}
