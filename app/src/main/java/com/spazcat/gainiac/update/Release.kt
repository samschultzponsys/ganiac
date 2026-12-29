package com.spazcat.gainiac.update

import org.json.JSONObject

/** Major.Minor version. */
data class Version(val major: Int, val minor: Int) : Comparable<Version> {
    override fun compareTo(other: Version) = compareValuesBy(this, other, Version::major, Version::minor)
    override fun toString() = "$major.$minor"

    companion object {
        private val PATTERN = Regex("""v?(\d{1,6})\.(\d{1,6})""")
        fun parse(text: String): Version? = PATTERN.matchEntire(text.trim())?.destructured?.let { (a, b) -> Version(a.toInt(), b.toInt()) }
    }
}

data class Release(val version: Version, val notes: String, val apkUrl: String, val apkSize: Long, val sha256: String?) {
    companion object {
        /** Reads GitHub's release JSON. Returns null when the release has no usable APK. */
        fun parse(json: String): Release? {
            val root = JSONObject(json)
            val version = Version.parse(root.optString("tag_name")) ?: return null
            val assets = root.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map(assets::getJSONObject)
                .firstOrNull { it.optString("name").endsWith(".apk") && it.optString("browser_download_url").startsWith("https://github.com/") }
                ?: return null
            return Release(
                version = version,
                notes = if (root.isNull("body")) "" else root.optString("body"),
                apkUrl = apk.getString("browser_download_url"),
                apkSize = apk.optLong("size"),
                sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
            )
        }
    }
}
