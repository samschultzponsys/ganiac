package com.spazcat.gainiac

import com.spazcat.gainiac.audio.AppControl
import com.spazcat.gainiac.audio.EffectKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsFileTest {
    private val sample = SettingsFile(mapOf("tv.emby.embyatv" to AppControl(true, 12), "com.google.android.youtube" to AppControl(false, -3)), EffectKind.LOUDNESS)

    @Test fun `survives a round trip`() = assertEquals(sample, SettingsFile.parse(sample.toJson()))

    @Test fun `gains outside the range are pulled back in`() {
        val wild = SettingsFile.parse(sample.toJson().replace("12", "500"))
        assertEquals(20, wild.apps.getValue("tv.emby.embyatv").gainDb)
    }

    @Test fun `rejects other files with a readable message`() {
        for (bad in listOf("", "hello", "[]", "{}", """{"format":"x"}""", """{"format":"gainiac-settings","version":1}""", """{"format":"gainiac-settings","version":1,"apps":{"a.b":5}}""")) {
            assertTrue(assertThrows(IllegalArgumentException::class.java) { SettingsFile.parse(bad) }.message!!.startsWith("This file is"
                .takeIf { bad != "{}" && "\"x\"" !in bad } ?: "This is not"))
        }
        assertTrue(assertThrows(IllegalArgumentException::class.java) { SettingsFile.parse(sample.toJson().replace("\"version\": 1", "\"version\": 2")) }.message!!.contains("newer"))
    }
}
