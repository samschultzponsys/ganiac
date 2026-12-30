package com.spazcat.gainiac.audio

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import com.spazcat.gainiac.AppLog
import com.spazcat.gainiac.Prefs
import com.spazcat.gainiac.SettingsFile

data class SessionRow(
    val sessionId: Int,
    /** Package name, or "uid:N" when it cannot be resolved. Gain settings are kept under this key. */
    val app: String,
    val label: String,
    val active: Boolean,
    val output: String?,
    val source: String,
    val effect: EffectStatus?,
)

data class AppControl(val enabled: Boolean = false, val gainDb: Int = 0)

data class EngineState(
    val running: Boolean = false,
    val dumpGranted: Boolean = false,
    val errors: List<String> = emptyList(),
    val sessions: List<SessionRow> = emptyList(),
    val controls: Map<String, AppControl> = emptyMap(),
    val kind: EffectKind = EffectKind.DYNAMICS,
)

/**
 * Finds audio sessions and keeps a gain effect on every session of each app the user switched on.
 *
 * Effects live on the engine thread. Dumps are read on a second thread so they never stall a ramp.
 * Rescans are driven by playback changes, not by polling.
 */
class GainEngine(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val engine = Handler(HandlerThread("gain-engine").apply { start() }.looper)
    private val scanner = Handler(HandlerThread("gain-scan").apply { start() }.looper)
    private val audio = context.getSystemService(AudioManager::class.java)

    // --- main thread only ---
    private val listeners = mutableSetOf<(EngineState) -> Unit>()
    var state = prefsState()
        private set

    // --- engine thread only ---
    private var running = false
    private var dumpGranted = false
    private var errors = emptyList<String>()
    private var sessions = emptyList<Found>()
    private val prefs = Prefs(context)
    private var kind = prefs.settings.kind
    private val controls = prefs.settings.apps.toMutableMap()
    private val effects = mutableMapOf<Int, SessionEffect>()
    private val announced = mutableMapOf<Int, String>() // session -> package, from effect-control broadcasts
    private val missingOnce = mutableSetOf<Int>()
    private var retries = 0

    private data class Found(val id: Int, val app: String, val label: String, val active: Boolean, val output: String?, val source: String)

    private val scan = Runnable { scanNow() }

    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            retries = 0
            rescan()
        }
    }

    private val announcements = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
            if (session <= 0 || pkg == null || pkg == context.packageName) return
            val open = intent.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION
            AppLog.add("$pkg announced session $session ${if (open) "open" else "closed"}")
            if (open) announced[session] = pkg else announced.remove(session)
            rescan()
        }
    }

    // ---- called from the main thread ----

    fun observe(listener: (EngineState) -> Unit) {
        listeners += listener
        listener(state)
    }

    fun stopObserving(listener: (EngineState) -> Unit) {
        listeners -= listener
    }

    fun start() = onEngine {
        if (running) return@onEngine
        running = true
        AppLog.add("Engine started")
        audio.registerAudioPlaybackCallback(playback, engine)
        val filter = IntentFilter(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(announcements, filter, null, engine, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(announcements, filter, null, engine)
        }
        rescan()
        publish()
    }

    /** Fades out and releases everything, then calls [done] on the main thread. */
    fun stop(done: () -> Unit = {}) = onEngine {
        if (!running) {
            main.post(done)
            return@onEngine
        }
        shutDown()
        var left = effects.size
        fun finished() {
            effects.clear()
            publish()
            main.post(done)
        }
        if (left == 0) finished()
        effects.values.toList().forEach { it.fadeOut { if (--left == 0) finished() } }
    }

    /** Releases everything at once. For when the service is being destroyed. */
    fun releaseNow() = onEngine {
        if (running) shutDown()
        effects.values.forEach { it.release() }
        effects.clear()
        publish()
    }

    private fun shutDown() {
        running = false
        engine.removeCallbacks(scan)
        audio.unregisterAudioPlaybackCallback(playback)
        context.unregisterReceiver(announcements)
        sessions = emptyList()
        announced.clear()
        missingOnce.clear()
        AppLog.add("Engine stopped")
    }

    /** Changes one app. With [save] off the change is only a trial, and is forgotten if the process dies. */
    fun setControl(app: String, control: AppControl, save: Boolean = true) = onEngine {
        val before = controls.put(app, control)
        if (before != control) {
            if (before?.enabled != control.enabled || control.enabled) {
                AppLog.add("$app: ${if (control.enabled) "on" else "off"}, ${control.gainDb} dB")
            }
            applyAll()
            publish()
        }
        if (save) save()
    }

    fun remove(app: String) = onEngine {
        if (controls.remove(app) != null) AppLog.add("$app: removed")
        applyAll()
        publish()
        save()
    }

    fun setKind(newKind: EffectKind) = onEngine {
        if (kind == newKind) return@onEngine
        kind = newKind
        AppLog.add("Effect type: ${newKind.label}")
        applyAll()
        publish()
        save()
    }

    /** Replaces every app's level, for an import. */
    fun replaceAll(settings: SettingsFile) = onEngine {
        controls.clear()
        controls += settings.apps
        kind = settings.kind
        AppLog.add("Imported ${settings.apps.size} apps")
        applyAll()
        publish()
        save()
    }

    private fun save() {
        prefs.settings = SettingsFile(controls.toMap(), kind)
    }

    /** Also repairs effects that died while the head unit slept. */
    fun requestRescan() = onEngine {
        retries = 0
        if (running) rescan()
    }

    /** What Android reported at a moment that went wrong, for the saved log. */
    @Volatile
    var snapshot: String? = null
        private set

    fun keepSnapshot(why: String) {
        scanner.post {
            snapshot = "$why, ${java.time.LocalDateTime.now()}\n" + SessionDumpParser.Source.entries.joinToString("\n") { source ->
                "--- ${source.service}\n" + runCatching { DumpReader.read(source.service) }.getOrElse { "not available: ${it.message}" }
            }
        }
    }

    // ---- engine thread ----

    private fun onEngine(block: () -> Unit) {
        engine.post(block)
    }

    /** Scans soon, and once more a little later because tracks can appear after the callback. */
    private fun rescan() {
        if (!running) return
        engine.removeCallbacks(scan)
        engine.postDelayed(scan, 250)
        engine.postDelayed(scan, 1500)
    }

    private fun scanNow() {
        scanner.post {
            val granted = context.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED
            val problems = mutableListOf<String>()
            val result = if (granted) {
                val dumps = mutableMapOf<SessionDumpParser.Source, String>()
                for (source in SessionDumpParser.Source.entries) {
                    try {
                        dumps[source] = DumpReader.read(source.service)
                    } catch (e: Exception) {
                        problems += e.message ?: e.toString()
                    }
                }
                SessionDumpParser.parse(dumps).also { problems += it.errors }
            } else {
                null
            }
            engine.post { scanned(granted, result, problems) }
        }
    }

    private fun scanned(granted: Boolean, result: SessionDumpParser.Result?, problems: List<String>) {
        if (!running) return
        if (problems != errors) problems.forEach { AppLog.add("Scan: $it") }
        dumpGranted = granted
        errors = problems

        val found = linkedMapOf<Int, Found>()
        result?.sessions?.forEach { s ->
            if (s.uid == Process.myUid()) return@forEach
            val (app, label) = identify(s.uid, announced[s.id])
            // Idle sessions of system services are noise.
            if (!s.active && (s.uid == null || s.uid % PER_USER_RANGE < Process.FIRST_APPLICATION_UID)) return@forEach
            found[s.id] = Found(s.id, app, label, s.active, s.output, s.sources.joinToString("+") { it.service.substringAfter("media.") })
        }
        if (result == null || problems.isNotEmpty()) {
            // Without a clean dump, app announcements are all we have to go on.
            announced.forEach { (id, pkg) ->
                found.getOrPut(id) { Found(id, pkg, labelOf(pkg), true, null, "announced by app") }
            }
        }

        // A session has to be missing from two scans before its effect goes, because apps recreate tracks on seek.
        val gone = effects.keys.filter { it !in found }
        val keep = sessions.filter { it.id in gone && it.id !in missingOnce }
        missingOnce.clear()
        missingOnce += keep.map { it.id }
        keep.forEach { found[it.id] = it.copy(active = false) }
        if (keep.isNotEmpty()) engine.postDelayed(scan, 1500)

        if (found.keys != sessions.mapTo(mutableSetOf()) { it.id }) {
            AppLog.add("Sessions: " + found.values.joinToString { "${it.id}=${it.app}${if (it.active) "" else " (idle)"}" }.ifEmpty { "none" })
        }
        sessions = found.values.sortedWith(compareByDescending<Found> { it.active }.thenBy { it.label.lowercase() }.thenBy { it.id })
        applyAll()

        if (effects.values.any { !it.status().attached } && retries < MAX_RETRIES) {
            retries++
            engine.postDelayed(scan, 2000L * retries)
        }
        publish()
    }

    /** Makes the attached effects match the sessions and switches. */
    private fun applyAll() {
        val wanted = sessions.filter { controls[it.app]?.enabled == true }.associateBy { it.id }
        effects.values.toList().forEach { e ->
            val session = wanted[e.sessionId]
            if (session != null && session.app == e.owner && e.kind == kind) return@forEach
            val stillThere = sessions.any { it.id == e.sessionId && it.app == e.owner }
            if (session == null && stillThere) {
                e.fadeOut { if (effects[e.sessionId] === e) effects.remove(e.sessionId) }
            } else {
                e.release()
                effects.remove(e.sessionId)
            }
        }
        wanted.values.forEach { s ->
            effects.getOrPut(s.id) { SessionEffect(s.id, s.app, kind, engine, ::publish) }
                .apply(controls.getValue(s.app).gainDb)
        }
    }

    private fun identify(uid: Int?, announcedBy: String?): Pair<String, String> {
        val packages = uid?.let { context.packageManager.getPackagesForUid(it) }?.sorted().orEmpty()
        val pkg = announcedBy?.takeIf { it in packages || uid == null } ?: packages.firstOrNull()
            ?: return "uid:${uid ?: "?"}" to "Unknown app"
        val shared = packages.size - 1
        return pkg to labelOf(pkg) + if (shared > 0 && pkg != announcedBy) " (or $shared more)" else ""
    }

    private fun labelOf(pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun prefsState() = Prefs(context).settings.let { EngineState(controls = it.apps, kind = it.kind) }

    private fun publish() {
        val next = EngineState(
            running = running,
            dumpGranted = dumpGranted,
            errors = errors,
            sessions = sessions.map { SessionRow(it.id, it.app, it.label, it.active, it.output, it.source, effects[it.id]?.status()) },
            controls = controls.toMap(),
            kind = kind,
        )
        main.post {
            if (next != state) {
                state = next
                listeners.toList().forEach { it(next) }
            }
        }
    }

    private companion object {
        const val PER_USER_RANGE = 100_000
        const val MAX_RETRIES = 3
    }
}
