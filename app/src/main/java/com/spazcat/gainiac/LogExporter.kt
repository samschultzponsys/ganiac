package com.spazcat.gainiac

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.spazcat.gainiac.audio.DumpReader
import com.spazcat.gainiac.audio.EngineState
import com.spazcat.gainiac.audio.SessionDumpParser
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object LogExporter {
    /** Writes the log and returns where it went. Blocking: call off the main thread. */
    fun save(context: Context, state: EngineState): String {
        val name = "gainiac-log-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}.txt"
        val text = build(state)
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                return saveToDownloads(context, name, text)
            } catch (e: Exception) {
                AppLog.add("Could not save to Downloads, using the app folder", e)
            }
        }
        val dir = context.getExternalFilesDir(null) ?: throw IOException("no storage available")
        return File(dir, name).apply { writeText(text) }.path
    }

    @android.annotation.TargetApi(29)
    private fun saveToDownloads(context: Context, name: String, text: String): String {
        val folder = "${Environment.DIRECTORY_DOWNLOADS}/Gainiac"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Downloads is not available")
        (context.contentResolver.openOutputStream(uri) ?: throw IOException("cannot write to $uri")).use { it.write(text.toByteArray()) }
        return "/sdcard/$folder/$name"
    }

    private fun build(state: EngineState) = buildString {
        fun section(title: String) = append("\n===== $title =====\n")
        append("Gainiac ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}), saved ${LocalDateTime.now()}\n")
        section("DEVICE")
        DeviceInfo.lines().forEach { (k, v) -> append("$k: $v\n") }
        section("STATE")
        append("running=${state.running} DUMP granted=${state.dumpGranted} effect type=${state.kind.label}\n")
        state.errors.forEach { append("scan error: $it\n") }
        state.controls.forEach { (app, c) -> append("control: $app $c\n") }
        state.sessions.forEach { append("$it\n") }
        section("EVENTS")
        append(AppLog.text()).append('\n')
        AppLog.lastCrash()?.let {
            section("LAST CRASH")
            append(it).append('\n')
        }
        section("EFFECTS IN ROM")
        DeviceInfo.allEffects()?.forEach { append("${it.name} / ${it.implementor} type=${it.type} uuid=${it.uuid} ${it.connectMode}\n") }
        SessionDumpParser.Source.entries.forEach { source ->
            section("DUMP ${source.service}")
            append(runCatching { DumpReader.read(source.service) }.getOrElse { "not available: ${it.message}" }).append('\n')
        }
    }
}
