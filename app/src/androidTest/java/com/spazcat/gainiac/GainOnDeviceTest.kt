package com.spazcat.gainiac

import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.spazcat.gainiac.audio.AppControl
import com.spazcat.gainiac.audio.DumpReader
import com.spazcat.gainiac.audio.EffectKind
import com.spazcat.gainiac.audio.SessionDumpParser
import com.spazcat.gainiac.audio.SessionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Runs on an emulator against another real app's session. Needs the tone fixture installed (see scripts/emulator-test.sh). */
@RunWith(AndroidJUnit4::class)
class GainOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as GainiacApp
    private val out = File(app.getExternalFilesDir(null), "results").apply { mkdirs() }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private fun screenshot(name: String) {
        SystemClock.sleep(800)
        instrumentation.uiAutomation.takeScreenshot()?.let { shot ->
            File(out, "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun toneRow(): SessionRow? = app.engine.state.sessions.find { it.app == TONE }

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 30_000
        while (!check()) {
            assertTrue("timed out waiting for $what; state=${app.engine.state}\n${AppLog.text()}", SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(100)
        }
    }

    private fun readings() =
        shell("logcat -d -s ToneFixture:I").lines().mapNotNull { it.substringAfter("rms ", "").substringBefore(" #").toIntOrNull() }

    /** Average output level in dB. Counts new readings instead of time, because slow emulators stall. */
    private fun level(): Double {
        val before = readings().size
        waitFor("15 new level readings") { readings().size >= before + 15 }
        return readings().takeLast(4).average() / 100
    }

    @Test
    fun gainChangesAnotherAppsLoudness() {
        val report = StringBuilder()
        shell("pm grant $TONE android.permission.RECORD_AUDIO")
        shell("am start -n $TONE/.ToneActivity")
        SystemClock.sleep(3000)

        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("the no-permission state") { app.engine.state.running && !app.engine.state.dumpGranted }
        screenshot("1-no-dump")

        shell("pm grant ${app.packageName} android.permission.DUMP")
        app.engine.requestRescan()
        waitFor("the tone session") { toneRow()?.active == true }
        SessionDumpParser.Source.entries.forEach { File(out, "${it.service}.txt").writeText(DumpReader.read(it.service)) }
        // Every service has to be readable and understood by itself on this Android version.
        SessionDumpParser.Source.entries.forEach { source ->
            val alone = SessionDumpParser.parse(mapOf(source to DumpReader.read(source.service)))
            report.append("${source.service} alone: ${alone.sessions.find { it.id == toneRow()!!.sessionId }} errors=${alone.errors}\n")
        }
        assertEquals(emptyList<String>(), app.engine.state.errors)
        report.append("row: ${toneRow()}\n")

        val stock = level()
        fun gain(db: Int) {
            app.engine.setControl(TONE, AppControl(true, db))
            waitFor("$db dB") { toneRow()?.effect.let { it != null && it.enabled && it.hasControl && it.reportedDb == db.toFloat() } }
        }
        for (kind in EffectKind.entries) {
            app.engine.setKind(kind)
            for (db in if (kind == EffectKind.DYNAMICS) listOf(0, 6, 12, -10) else listOf(6)) {
                gain(db)
                val change = level() - stock
                report.append("${kind.label} $db dB: measured %+.1f dB\n".format(change))
                File(out, "report.txt").writeText(report.toString())
                assertEquals("${kind.label} at $db dB\n$report", db.toDouble(), change, 1.5)
            }
        }
        app.engine.setKind(EffectKind.DYNAMICS)
        gain(12)
        SystemClock.sleep(500)
        screenshot("2-gain-on")
        shell("cmd uimode night yes")
        SystemClock.sleep(1500)
        screenshot("3-gain-on-dark")

        app.engine.setControl(TONE, AppControl(false, 12))
        waitFor("release") { toneRow()?.effect == null }
        assertEquals("audio returns to stock", stock, level(), 0.5)
        for ((name, screen) in listOf("4-changelog" to ChangelogActivity::class.java, "4-settings" to SettingsActivity::class.java,
            "4-help" to HelpActivity::class.java,
            "4-picker" to AppPickerActivity::class.java, "4-diagnostics" to DiagnosticsActivity::class.java)) {
            app.startActivity(Intent(app, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            SystemClock.sleep(1500)
            screenshot(name)
        }

        gain(6)
        GainService.setActive(app, false)
        waitFor("stop") { !app.engine.state.running && app.engine.state.sessions.isEmpty() }
        assertEquals("stopping restores stock audio", stock, level(), 0.5)

        GainService.setActive(app, true)
        waitFor("the saved gain to come back by itself") { toneRow()?.effect.let { it != null && it.enabled && it.reportedDb == 6f } }
        assertEquals("the saved gain is back", stock + 6, level(), 1.0)
        val log = LogExporter.save(app, app.engine.state)
        report.append("log: $log\n")
        val text = shell("cat $log")
        assertTrue("log has the dumps", text.contains("DUMP media.audio_flinger") && text.contains("SDK_INT"))
        File(out, "report.txt").writeText(report.toString())
    }

    private companion object { const val TONE = "com.spazcat.gainiac.tone" }
}
