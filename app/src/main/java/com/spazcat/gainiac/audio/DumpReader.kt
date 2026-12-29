package com.spazcat.gainiac.audio

import android.annotation.SuppressLint
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Reads the text dump of a system service. Needs the DUMP permission. Blocking: call off the main thread. */
object DumpReader {
    private const val TIMEOUT_MS = 5_000L
    private const val MAX_BYTES = 4 * 1024 * 1024

    /** Asks the service directly, then falls back to the `dumpsys` program if the ROM blocks that. */
    fun read(service: String): String = try {
        viaBinder(service)
    } catch (direct: Exception) {
        try {
            viaDumpsys(service)
        } catch (fallback: Exception) {
            throw IOException("$service: direct read failed ($direct); dumpsys failed ($fallback)")
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun viaBinder(service: String): String {
        val binder = Class.forName("android.os.ServiceManager")
            .getDeclaredMethod("getService", String::class.java)
            .invoke(null, service) as IBinder? ?: throw IOException("service not available")
        val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe()
        return readEnd.use {
            writeEnd.use { binder.dumpAsync(it.fileDescriptor, emptyArray()) }
            checked(readFully(readEnd))
        }
    }

    private fun readFully(from: ParcelFileDescriptor): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        val poll = StructPollfd().apply {
            fd = from.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        while (out.size() < MAX_BYTES) {
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0 || Os.poll(arrayOf(poll), left.toInt()) == 0) throw IOException("timed out")
            val n = Os.read(from.fileDescriptor, buffer, 0, buffer.size)
            if (n <= 0) break
            out.write(buffer, 0, n)
        }
        return out.toString("UTF-8")
    }

    private fun viaDumpsys(service: String): String {
        val process = ProcessBuilder("/system/bin/dumpsys", "-t", "5", service).redirectErrorStream(true).start()
        try {
            process.outputStream.close()
            val text = process.inputStream.bufferedReader().readText()
            process.waitFor(1, TimeUnit.SECONDS)
            return checked(text)
        } finally {
            process.destroy()
        }
    }

    private fun checked(text: String): String {
        if (text.isBlank()) throw IOException("empty dump")
        if (text.length < 500 && text.contains("Permission Denial", ignoreCase = true)) throw IOException(text.trim())
        return text
    }
}

private operator fun Array<ParcelFileDescriptor>.component1() = this[0]
private operator fun Array<ParcelFileDescriptor>.component2() = this[1]
