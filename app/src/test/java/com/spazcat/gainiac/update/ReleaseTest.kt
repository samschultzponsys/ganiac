package com.spazcat.gainiac.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private fun json(tag: String = "v0.2", url: String = "https://github.com/o/r/releases/download/v0.2/gainiac-0.2.apk") = """
        {"tag_name":"$tag","body":"Notes","assets":[
          {"name":"other.txt","browser_download_url":"https://github.com/x","size":1},
          {"name":"gainiac-0.2.apk","browser_download_url":"$url","size":1234,"digest":"sha256:abc"}]}"""

    @Test fun `versions compare by number`() {
        fun v(s: String) = Version.parse(s)!!
        assertTrue(v("2.0") > v("1.9"))
        assertTrue(v("v0.2") > v("0.1"))
        assertEquals(v("v1.3"), v("1.3"))
        for (bad in listOf("", "1", "1.2.3", "1.2-beta", "latest")) assertNull(bad, Version.parse(bad))
    }

    @Test fun `reads the apk from a release`() {
        assertEquals(
            Release(Version(0, 2), "Notes", "https://github.com/o/r/releases/download/v0.2/gainiac-0.2.apk", 1234, "abc"),
            Release.parse(json()),
        )
    }

    @Test fun `ignores releases it cannot use`() {
        assertNull(Release.parse(json(tag = "nightly")))
        assertNull(Release.parse(json(url = "http://evil.example/gainiac.apk")))
        assertNull(Release.parse("""{"tag_name":"v0.2","assets":[]}"""))
    }
}
