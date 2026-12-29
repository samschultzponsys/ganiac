package com.spazcat.gainiac.calibrate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibratorTest {
    private val music = CalApp("music", "Music")
    private val emby = CalApp("emby", "Emby")
    private val heard = mutableMapOf<String, Int>()
    private val cal = Calibrator { app, gain -> heard[app.key] = gain }
    private var now = 0L
    private var volume = Volume(10, -20f)

    private fun play(seconds: Int, app: CalApp?, rms: Float? = -20f, peak: Float = -8f) = repeat(seconds * 4) {
        now += 250
        cal.tick(now, listOfNotNull(app), rms?.let { Reading(it, peak) }, volume)
    }
    private inline fun <reified T : Step> step() = cal.step as? T ?: throw AssertionError("step is ${cal.step}")
    private fun reference() { play(30, music, -20f); cal.accept() }

    @Test fun `matches a quiet app to the reference`() {
        play(30, music, -20f)
        assertEquals(0, step<Step.Confirm>().gainDb)
        cal.accept()
        play(30, emby, -31f)
        assertEquals(11, step<Step.Confirm>().gainDb)
        assertEquals(11, heard["emby"])
        cal.nudge(1)
        cal.accept()
        assertEquals(listOf(0, 12), cal.results.map { it.gainDb })
        assertEquals(12, heard["emby"])
        assertEquals(Step.Waiting, cal.step)
    }

    @Test fun `asks and then waits as long as the user needs`() {
        play(30, music)
        val asked = step<Step.Confirm>()
        play(600, null, null)
        assertEquals(asked, cal.step)
    }

    @Test fun `does not ask before the sound has settled`() {
        play(6, music)
        assertEquals(0f, step<Step.Listening>().progress)
        play(10, music)
        assertTrue(step<Step.Listening>().progress in 0.1f..0.99f)
    }

    @Test fun `turning the knob while listening starts the reading again`() {
        play(18, music, -40f)
        volume = Volume(14, -12f)
        play(3, music, -20f)
        assertEquals(0f, step<Step.Listening>().progress)
        play(25, music, -20f)
        assertEquals(-20f, step<Step.Confirm>().levelDb!!, 0.1f)
    }

    @Test fun `a match made with the knob becomes gain once the knob is back`() {
        reference()
        play(30, emby, null)
        volume = Volume(14, -12f)
        play(3, emby, null)
        cal.accept()
        assertEquals(Step.RestoreVolume(emby, 8, 10), cal.step)
        assertEquals("no jump while the knob is up", 0, heard["emby"])
        play(5, emby, null)
        assertEquals(0, heard["emby"])
        volume = Volume(10, -20f)
        play(1, emby, null)
        assertEquals(8, heard["emby"])
        assertEquals(8, cal.results.last().gainDb)
    }

    @Test fun `turning the knob down for a loud app applies at once`() {
        reference()
        play(30, emby, null)
        volume = Volume(8, -26f)
        play(1, emby, null)
        cal.accept()
        assertEquals(-6, cal.results.last().gainDb)
        assertEquals(Step.Waiting, cal.step)
    }

    @Test fun `goes by ear when nothing can be measured`() {
        play(25, music, null)
        assertNull(step<Step.Confirm>().levelDb)
        cal.accept()
        play(25, emby, -96f)
        assertNull(step<Step.Confirm>().levelDb)
        repeat(9) { cal.nudge(1) }
        cal.accept()
        assertEquals(9, cal.results.last().gainDb)
        assertEquals(0, cal.suggestedCut())
    }

    @Test fun `short sounds, finished apps and skipped apps are ignored`() {
        play(2, CalApp("nav", "Navigation"))
        play(5, null, null)
        assertEquals(Step.Waiting, cal.step)
        reference()
        play(30, music)
        assertEquals(Step.Waiting, cal.step)
        play(10, emby)
        cal.skip()
        play(30, emby)
        assertEquals(Step.Waiting, cal.step)
    }

    @Test fun `closing the app goes back to waiting`() {
        play(10, music)
        play(7, null, null)
        step<Step.Listening>()
        play(3, null, null)
        assertEquals(Step.Waiting, cal.step)
    }

    @Test fun `gain stays in range`() {
        reference()
        play(30, emby, -60f)
        assertEquals(20, step<Step.Confirm>().gainDb)
        cal.nudge(1)
        assertEquals(20, step<Step.Confirm>().gainDb)
    }

    @Test fun `offers to bring everything down when a boost would be squashed`() {
        reference()
        play(30, emby, -32f, peak = -2f)
        cal.accept()
        assertEquals(12, cal.results.last().gainDb)
        assertEquals(11, cal.suggestedCut()) // -2 + 12 is 11 dB over the -1 dB limiter
        cal.cutAll(11)
        assertEquals(listOf(-11, 1), cal.results.map { it.gainDb })
        assertEquals(1, heard["emby"])
        assertEquals(0, cal.suggestedCut())
    }

    @Test fun `quiet passages do not drag the average down`() {
        val steady = LevelAverager().apply { repeat(80) { add(-20f, -10f) } }
        val gaps = LevelAverager().apply { repeat(80) { add(if (it % 4 == 0) -55f else -20f, -10f); add(-90f, -90f) } }
        assertEquals(steady.averageDb!!, gaps.averageDb!!, 0.1f)
        assertTrue(gaps.settled)
    }

    @Test fun `sound that keeps changing still finishes and says so`() {
        val a = LevelAverager()
        var level = -65f
        repeat(179) { a.add(level, level); level += 0.33f }
        assertFalse(a.settled && a.count < 179 && !a.uneven)
        a.add(level, level)
        assertTrue(a.settled)
    }
}
