package com.spazcat.gainiac.update

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.spazcat.gainiac.AppLog
import com.spazcat.gainiac.BuildConfig
import com.spazcat.gainiac.Prefs
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data object Available : UpdateStatus
    data class Downloading(val percent: Int) : UpdateStatus
    data object Installing : UpdateStatus
    data class Failed(val message: String) : UpdateStatus
}

/**
 * Checks GitHub Releases and installs newer versions. This package is the only code that uses the network.
 * Status and [available] are read and changed on the main thread.
 */
class Updater(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs = Prefs(context)
    private val listeners = mutableSetOf<() -> Unit>()

    var status: UpdateStatus = UpdateStatus.Idle
        private set(value) {
            field = value
            listeners.toList().forEach { it() }
        }

    /** The newest release, when it is newer than this app. */
    var available: Release? = prefs.cachedRelease?.let { runCatching { Release.parse(it) }.getOrNull() }?.takeIf(::isNewer)
        private set

    private val busy get() = status.let { it is UpdateStatus.Checking || it is UpdateStatus.Downloading || it is UpdateStatus.Installing }

    fun observe(listener: () -> Unit) {
        listeners += listener
        listener()
    }

    fun stopObserving(listener: () -> Unit) {
        listeners -= listener
    }

    private var lastAttempt = 0L

    /** Runs when the app opens, at boot and when the head unit wakes. At most one request per [interval], to stay far from GitHub's limits. */
    fun autoCheck(interval: Long = CHECK_INTERVAL_MS) {
        val age = System.currentTimeMillis() - prefs.lastUpdateCheck
        if (!prefs.autoCheckUpdates || age in 0 until interval) return
        // After a failure, such as no network yet, leave it for a while.
        val now = SystemClock.elapsedRealtime()
        if (lastAttempt != 0L && now - lastAttempt < minOf(interval, RETRY_INTERVAL_MS)) return
        lastAttempt = now
        check()
    }

    fun check() {
        if (busy) return
        status = UpdateStatus.Checking
        worker.execute {
            val result = runCatching { fetchLatest() }
            main.post {
                result.onSuccess { release ->
                    prefs.lastUpdateCheck = System.currentTimeMillis()
                    available = release?.takeIf(::isNewer)
                    status = if (available != null) UpdateStatus.Available else UpdateStatus.UpToDate
                }.onFailure { fail("Update check failed", it) }
            }
        }
    }

    fun install() {
        val release = available ?: return
        if (busy) return
        status = UpdateStatus.Downloading(0)
        worker.execute {
            try {
                val apk = download(release)
                main.post { status = UpdateStatus.Installing }
                ApkInstaller.install(context, apk)
            } catch (e: Exception) {
                main.post { fail("Update failed", e) }
            }
        }
    }

    /** Called with Android's answer when an install did not go through. */
    fun installFailed(message: String) {
        AppLog.add("Install failed: $message")
        status = UpdateStatus.Failed(message)
    }

    private fun fail(what: String, error: Throwable) {
        AppLog.add(what, error)
        status = UpdateStatus.Failed("$what: ${error.message ?: error.javaClass.simpleName}")
    }

    private fun isNewer(release: Release) = Version.parse(BuildConfig.VERSION_NAME)?.let { release.version > it } ?: false

    private fun fetchLatest(): Release? {
        val connection = open("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            return when (val code = connection.responseCode) {
                200 -> connection.inputStream.bufferedReader().readText().let { json -> Release.parse(json).also { prefs.cachedRelease = json } }
                404 -> null // No permanently signed release yet.
                403, 429 -> throw IOException(rateLimitMessage(connection))
                else -> throw IOException("GitHub answered $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun rateLimitMessage(connection: HttpURLConnection): String {
        val reset = connection.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()
        val limited = connection.getHeaderField("X-RateLimit-Remaining") == "0"
        if (!limited || reset == null) return "GitHub refused the request. Try again later."
        return "GitHub's request limit is used up. Try again after ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(reset * 1000))}."
    }

    private fun download(release: Release): File {
        val dir = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "gainiac-${release.version}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        val connection = open(release.apkUrl)
        try {
            if (connection.responseCode != 200) throw IOException("download answered ${connection.responseCode}")
            var done = 0L
            var shown = 0
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        val percent = if (release.apkSize > 0) (done * 100 / release.apkSize).toInt().coerceAtMost(100) else 0
                        if (percent != shown) {
                            shown = percent
                            main.post { status = UpdateStatus.Downloading(percent) }
                        }
                    }
                }
            }
            if (release.apkSize > 0 && done != release.apkSize) throw IOException("download was cut short")
        } finally {
            connection.disconnect()
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (release.sha256 != null && !release.sha256.equals(actual, ignoreCase = true)) throw IOException("download is damaged (checksum mismatch)")
        return file
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Gainiac-Updater")
    }

    companion object {
        private const val RETRY_INTERVAL_MS = 30 * 60 * 1000L
        private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

        /** GitHub itself may repeat an old answer for a minute, so asking sooner is pointless. */
        const val WHEN_LOOKING_MS = 60 * 1000L
    }
}
