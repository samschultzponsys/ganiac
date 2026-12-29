package com.spazcat.gainiac.audio

/**
 * Turns the text of three audio service dumps into a list of audio sessions.
 *
 * Pure Kotlin with no Android calls, so it can be unit tested against sample dumps. All knowledge
 * of dump text formats lives in this file. The formats were checked against AOSP 10 to 14 sources.
 *
 * What each service gives us:
 *  - `audio`              Android 12+: session, UID, PID and player state on one line (the best source).
 *                         Android 10/11: the same line without the session, so only a PID to UID map.
 *  - `media.audio_policy` session, UID and active state on every version.
 *  - `media.audio_flinger` session and PID of each real track, the output type, and session owners.
 */
object SessionDumpParser {

    enum class Source(val service: String) {
        AUDIO("audio"),
        POLICY("media.audio_policy"),
        FLINGER("media.audio_flinger"),
    }

    data class Session(
        val id: Int,
        val uid: Int?,
        val pid: Int?,
        val active: Boolean,
        /** AudioFlinger thread type such as MIXER, DIRECT or OFFLOAD, when known. */
        val output: String?,
        val sources: Set<Source>,
    )

    /** [errors] is never swallowed: the UI shows it and the log records it. */
    data class Result(val sessions: List<Session>, val errors: List<String>)

    private class Finding(
        val source: Source,
        val session: Int?,
        val uid: Int? = null,
        val pid: Int? = null,
        val active: Boolean = false,
        val output: String? = null,
    )

    fun parse(dumps: Map<Source, String>): Result {
        val errors = mutableListOf<String>()
        val findings = mutableListOf<Finding>()
        for ((source, text) in dumps) {
            try {
                val found = when (source) {
                    Source.AUDIO -> parseAudioService(text)
                    Source.POLICY -> parsePolicy(text)
                    Source.FLINGER -> parseFlinger(text)
                }
                if (found == null) {
                    errors += "${source.service}: dump format not recognised (${text.length} characters)"
                } else {
                    findings += found
                }
            } catch (e: RuntimeException) {
                errors += "${source.service}: could not parse dump: $e"
            }
        }
        return Result(merge(findings), errors)
    }

    private fun merge(findings: List<Finding>): List<Session> {
        val uidByPid = findings.filter { it.pid != null && it.uid != null }.associate { it.pid!! to it.uid!! }
        return findings
            // Session 0 is the global mix and negative IDs are other global chains: never list them.
            .filter { it.session != null && it.session > 0 }
            .groupBy { it.session!! }
            .map { (id, group) ->
                // Prefer the owner of a playing track, then the most direct source.
                val best = group.sortedWith(compareByDescending<Finding> { it.active }.thenBy { it.source })
                val uid = best.firstNotNullOfOrNull { it.uid }
                    ?: best.firstNotNullOfOrNull { f -> f.pid?.let(uidByPid::get) }
                Session(
                    id = id,
                    uid = uid,
                    pid = best.firstNotNullOfOrNull { it.pid },
                    active = group.any { it.active },
                    output = best.firstNotNullOfOrNull { it.output },
                    sources = group.mapTo(sortedSetOf()) { it.source },
                )
            }
            .sortedWith(compareByDescending<Session> { it.active }.thenBy { it.id })
    }

    // ---- audio (AudioService, PlaybackActivityMonitor) ----

    // 12+:   AudioPlaybackConfiguration piid:15 deviceId:2 type:... u/pid:10123/4567 state:started attr:... sessionId:1001
    // 10/11: ID:15 -- type:... -- u/pid:10123/4567 -- state:started -- attr:...
    private val PLAYER = Regex("""^\s*(?:AudioPlaybackConfiguration piid:|ID:)\d+\s.*?\bu/pid:\s*(\d+)/(\d+).*?\bstate:\s*(\w+)""")
    private val PLAYER_SESSION = Regex("""\bsessionId:\s*(\d+)""")

    private fun parseAudioService(text: String): List<Finding>? {
        if (!text.contains("PlaybackActivityMonitor")) return null
        return text.lineSequence().mapNotNull { line ->
            val m = PLAYER.find(line) ?: return@mapNotNull null
            val state = m.groupValues[3]
            Finding(
                Source.AUDIO,
                session = if (state == "released") null else PLAYER_SESSION.find(line)?.groupValues?.get(1)?.toIntOrNull(),
                uid = m.groupValues[1].toIntOrNull(),
                pid = m.groupValues[2].toIntOrNull(),
                active = state == "started",
            )
        }.toList()
    }

    // ---- media.audio_policy ----

    // 13+:   Port ID: 45; Session ID: 1001; uid 10123; State: Active
    // 10-12: - Port Id: 45 Session Id: 1001 UID: 10123      (then "- State: Active" a few lines later)
    private val CLIENT = Regex("""Port I[dD]:\s*\d+[;,]?\s+Session I[dD]:\s*(\d+)[;,]?\s+(?:UID|uid):?\s*(\d+)(?:.*?State:\s*(\w+))?""")
    private val CLIENT_STATE = Regex("""^\s*-?\s*State:\s*(\w+)""")
    private val POLICY_MARKER = Regex("""AudioPolicyManager|AudioPolicyService|AudioPolicyInterface""")
    private val INPUTS = Regex("""^\s*-?\s*(?:Inputs\b|AudioRecord clients)""")
    private val OUTPUTS = Regex("""^\s*-?\s*(?:Outputs\b|AudioTrack (?:active )?)""")

    private fun parsePolicy(text: String): List<Finding>? {
        val found = mutableListOf<Finding>()
        var recording = false
        var pending: MatchResult? = null

        fun flush(state: String?) {
            pending?.let {
                found += Finding(Source.POLICY, it.groupValues[1].toIntOrNull(), it.groupValues[2].toIntOrNull(), active = state == "Active")
            }
            pending = null
        }
        for (line in text.lineSequence()) {
            if (INPUTS.containsMatchIn(line)) { flush(null); recording = true }
            if (OUTPUTS.containsMatchIn(line)) { flush(null); recording = false }
            val client = CLIENT.find(line)
            if (client != null) {
                flush(null)
                if (recording) continue
                pending = client
                client.groupValues[3].takeIf { it.isNotEmpty() }?.let(::flush)
            } else if (pending != null) {
                CLIENT_STATE.find(line)?.let { flush(it.groupValues[1]) }
            }
        }
        flush(null)
        return found.takeIf { it.isNotEmpty() || POLICY_MARKER.containsMatchIn(text) }
    }

    // ---- media.audio_flinger ----

    private val THREAD = Regex("""^(Output|Input) thread .*\btype \d+ \((\w+)\)""")
    // Playback tables put Client straight after Active. Record tables put Id there.
    private val TRACK_HEADER = Regex("""\bActive\s+Client(?:\s*\([^)]*\))?\s+Session\b""")
    private val TRACK = Regex("""^\s+(?:F\d+\s+)?(?:\S\s+)?\d+\s+(yes|no)\s+(\d+)(?:\s*/\s*(\d+))?\s+(\d+)\s""")
    private val WHITESPACE = Regex("""\s+""")

    private fun parseFlinger(text: String): List<Finding>? {
        val found = mutableListOf<Finding>()
        var recognised = false
        var output: String? = null
        var inTracks = false
        var columns: List<String>? = null // of the "Global session refs" or "Notification Clients" table

        for (line in text.lineSequence()) {
            val thread = THREAD.find(line)
            if (thread != null) {
                recognised = true
                inTracks = false
                columns = null
                output = thread.groupValues[2].takeIf { thread.groupValues[1] == "Output" }
                continue
            }
            if (TRACK_HEADER.containsMatchIn(line)) {
                recognised = true
                inTracks = true
                continue
            }
            if (line.contains("Effect Chains")) inTracks = false
            if (inTracks) {
                TRACK.find(line)?.let {
                    val (active, pid, uid, session) = it.destructured
                    found += Finding(
                        Source.FLINGER, session.toIntOrNull(), uid.toIntOrNull(), pid.toIntOrNull(),
                        active = active == "yes", output = output,
                    )
                }
                continue
            }

            // "session cnt pid uid name" (11+), "session pid count" (10) or "pid uid name": read by column name.
            val cells = line.trim().split(WHITESPACE)
            if (cells.first() == "session" && "pid" in cells || cells.first() == "pid" && "uid" in cells) {
                recognised = true
                columns = cells
                continue
            }
            val header = columns ?: continue
            if (cells.first().toIntOrNull() == null) {
                columns = null
                continue
            }
            fun cell(name: String) = header.indexOf(name).takeIf { it >= 0 }?.let(cells::getOrNull)?.toIntOrNull()
            found += Finding(Source.FLINGER, cell("session"), cell("uid"), cell("pid"))
        }
        return found.takeIf { recognised }
    }
}
