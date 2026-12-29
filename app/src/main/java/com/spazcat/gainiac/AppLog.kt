package com.spazcat.gainiac

import android.content.Context
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Recent events, kept in memory for "Save log". The last crash is kept on disk. */
object AppLog {
    private const val MAX_LINES = 1000
    private val time = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")
    private val lines = ArrayDeque<String>()
    private var crashFile: File? = null

    fun init(context: Context) {
        val file = File(context.filesDir, "last-crash.txt")
        crashFile = file
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.writeText("${LocalDateTime.now()} on ${thread.name}\n${Log.getStackTraceString(error)}\n\n${text()}") }
            previous?.uncaughtException(thread, error)
        }
    }

    @Synchronized
    fun add(message: String, error: Throwable? = null) {
        Log.i("Gainiac", message, error)
        lines += "${LocalDateTime.now().format(time)}  $message" + if (error != null) "\n" + Log.getStackTraceString(error).trimEnd() else ""
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    fun lastCrash(): String? = crashFile?.takeIf { it.exists() }?.readText()
}
