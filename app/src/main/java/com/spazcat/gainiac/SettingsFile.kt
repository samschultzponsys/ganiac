package com.spazcat.gainiac

import com.spazcat.gainiac.audio.AppControl
import com.spazcat.gainiac.audio.EffectKind
import com.spazcat.gainiac.audio.MAX_GAIN_DB
import com.spazcat.gainiac.audio.MIN_GAIN_DB
import org.json.JSONException
import org.json.JSONObject

/** The JSON used both to store app levels and to copy them from one car to the other. */
data class SettingsFile(val apps: Map<String, AppControl>, val kind: EffectKind = EffectKind.DYNAMICS) {

    fun toJson(): String = JSONObject()
        .put("format", FORMAT)
        .put("version", 1)
        .put("effect", kind.name)
        .put("apps", JSONObject().also { all -> apps.toSortedMap().forEach { (app, c) -> all.put(app, JSONObject().put("gainDb", c.gainDb).put("on", c.enabled)) } })
        .toString(2)

    companion object {
        const val NAME = "gainiac-settings.json"
        private const val FORMAT = "gainiac-settings"
        private val PACKAGE = Regex("""[A-Za-z]\w*(\.[A-Za-z]\w*)+""")

        /** Throws [IllegalArgumentException] with a readable message when the text is not a settings file. */
        fun parse(text: String): SettingsFile {
            try {
                val root = JSONObject(text)
                require(root.optString("format") == FORMAT) { "This is not a Gainiac settings file." }
                require(root.getInt("version") == 1) { "This file is from a newer version of Gainiac. Update first." }
                val apps = root.getJSONObject("apps")
                return SettingsFile(
                    apps = apps.keys().asSequence().filter(PACKAGE::matches).associateWith { app ->
                        apps.getJSONObject(app).let { AppControl(it.getBoolean("on"), it.getInt("gainDb").coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)) }
                    },
                    kind = EffectKind.entries.find { it.name == root.optString("effect") } ?: EffectKind.DYNAMICS,
                )
            } catch (e: JSONException) {
                throw IllegalArgumentException("This file is damaged or is not a Gainiac settings file.", e)
            }
        }
    }
}
