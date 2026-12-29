package com.spazcat.gainiac.audio

import com.spazcat.gainiac.audio.SessionDumpParser.Source
import com.spazcat.gainiac.audio.SessionDumpParser.Source.AUDIO
import com.spazcat.gainiac.audio.SessionDumpParser.Source.FLINGER
import com.spazcat.gainiac.audio.SessionDumpParser.Source.POLICY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDumpParserTest {
    private fun sample(name: String) = javaClass.getResource("/$name.txt")!!.readText()
    private fun parse(vararg dumps: Pair<Source, String>) = SessionDumpParser.parse(dumps.toMap().mapValues { sample(it.value) })

    @Test fun `android 13, all services`() {
        val result = parse(AUDIO to "audio-13", POLICY to "policy-13", FLINGER to "flinger-13")
        assertEquals(emptyList<String>(), result.errors)
        assertEquals(listOf(1001, 17, 1009), result.sessions.map { it.id })
        val emby = result.sessions[0]
        assertEquals(10123, emby.uid)
        assertEquals(4567, emby.pid)
        assertTrue(emby.active)
        assertEquals("DIRECT", emby.output)
        assertEquals(setOf(AUDIO, POLICY, FLINGER), emby.sources)
        val youtube = result.sessions[2]
        assertEquals(10130, youtube.uid)
        assertFalse(youtube.active)
        assertEquals("MIXER", youtube.output)
    }

    @Test fun `android 10, all services`() {
        val result = parse(AUDIO to "audio-10", POLICY to "policy-10", FLINGER to "flinger-10")
        assertEquals(emptyList<String>(), result.errors)
        assertEquals(listOf(1001, 17, 1009), result.sessions.map { it.id })
        assertEquals(10123, result.sessions[0].uid)
        assertTrue(result.sessions[0].active)
        assertEquals(10130, result.sessions[2].uid)
        assertFalse(result.sessions[2].active)
    }

    @Test fun `android 10 flinger finds the uid through the pid`() {
        val emby = parse(AUDIO to "audio-10", FLINGER to "flinger-10").sessions.first { it.id == 1001 }
        assertEquals(4567, emby.pid)
        assertEquals(10123, emby.uid)
    }

    @Test fun `each service works alone on android 13`() {
        for ((source, name) in listOf(AUDIO to "audio-13", POLICY to "policy-13", FLINGER to "flinger-13")) {
            val emby = parse(source to name).sessions.first()
            assertEquals(name, 1001, emby.id)
            assertEquals(name, 10123, emby.uid)
            assertTrue(name, emby.active)
        }
    }

    /** Captured by GainOnDeviceTest on stock Android emulators while the tone fixture was playing. */
    @Test fun `real dumps from android 10 to 14`() {
        for ((api, session) in mapOf(29 to 17, 30 to 9, 31 to 89, 33 to 145, 34 to 81)) {
            val dumps = Source.entries.associateWith { sample("real/api$api-${it.name.lowercase()}") }
            val all = SessionDumpParser.parse(dumps)
            assertEquals("api $api", emptyList<String>(), all.errors)
            val tone = all.sessions.first { it.id == session }
            assertTrue("api $api", tone.active && tone.output == "MIXER" && tone.uid!! >= 10000 && tone.pid != null)
            assertEquals("api $api", tone.uid, SessionDumpParser.parse(dumps - FLINGER).sessions.first { it.id == session }.uid)
            assertEquals("api $api", tone.uid, SessionDumpParser.parse(dumps - POLICY).sessions.first { it.id == session }.uid)
        }
    }

    @Test fun `global, released and recording sessions are never listed`() {
        val ids = parse(AUDIO to "audio-13", POLICY to "policy-13", FLINGER to "flinger-13").sessions.map { it.id }
        assertFalse(0 in ids)
        assertFalse(1017 in ids)
        assertFalse(2001 in ids)
    }

    @Test fun `track rows with a uid beside the pid`() {
        val dump = sample("flinger-13").replace("Active Client Session", "Active Client(pid/uid) Session").replace("yes   4567 ", "yes   4567/ 10123 ")
        val emby = SessionDumpParser.parse(mapOf(FLINGER to dump)).sessions.first()
        assertEquals(1001, emby.id)
        assertEquals(10123, emby.uid)
        assertEquals(4567, emby.pid)
    }

    @Test fun `unknown formats are reported, not thrown`() {
        for (garbage in listOf("", "\u0000\u0001", "Something else entirely\n 1 2 3")) {
            val result = SessionDumpParser.parse(Source.entries.associateWith { garbage })
            assertTrue(result.sessions.isEmpty())
            assertEquals(3, result.errors.size)
        }
    }

    @Test fun `one bad service does not hide the others`() {
        val result = SessionDumpParser.parse(mapOf(AUDIO to sample("audio-13"), FLINGER to "vendor nonsense"))
        assertEquals(1001, result.sessions.first().id)
        assertEquals(1, result.errors.size)
    }

    @Test fun `truncated and oversized numbers do not crash`() {
        val dumps = mapOf(AUDIO to "audio-13", POLICY to "policy-10", FLINGER to "flinger-13").mapValues { sample(it.value) }
        for (cut in 0..100) SessionDumpParser.parse(dumps.mapValues { (_, v) -> v.take(v.length * cut / 100) })
        val huge = SessionDumpParser.parse(mapOf(POLICY to "Port ID: 1; Session ID: 99999999999; uid 10123; State: Active"))
        assertTrue(huge.sessions.isEmpty())
    }

    @Test fun `quiet device is not an error`() {
        val result = SessionDumpParser.parse(
            mapOf(AUDIO to "PlaybackActivityMonitor dump time: 1\n  players:\n", POLICY to "AudioPolicyManager: 0x1\n", FLINGER to "Global session refs:\n  session  cnt     pid    uid  name\n"),
        )
        assertEquals(emptyList<String>(), result.errors)
        assertNull(result.sessions.firstOrNull())
    }
}
