package com.velvet.app.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure updater logic: version comparison + GitHub release JSON parsing (network is phone-tested). */
class UpdateCheckerTest {

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(UpdateChecker.isNewer("1.3.0", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("1.2.0", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("1.2.0", "1.3.0"))
        // Numeric, not lexicographic: 1.10 > 1.9.
        assertTrue(UpdateChecker.isNewer("1.10.0", "1.9.9"))
        assertTrue(UpdateChecker.isNewer("v1.3.0", "1.2.9"))
        assertEquals(0, UpdateChecker.compareVersions("v1.2.0", "1.2.0"))
        assertEquals(0, UpdateChecker.compareVersions("1.2", "1.2.0"))
    }

    @Test
    fun parsesLatestReleaseWithApkAsset() {
        val json = """
            {
              "tag_name": "v1.3.0",
              "body": "Search fixes\nSeek bar rework",
              "html_url": "https://github.com/plumbyte-dev/Velvet/releases/tag/v1.3.0",
              "assets": [
                {"name": "notes.txt", "browser_download_url": "https://example.com/notes.txt", "size": 10},
                {"name": "Velvet-1.3.0.apk", "browser_download_url": "https://github.com/plumbyte-dev/Velvet/releases/download/v1.3.0/Velvet-1.3.0.apk", "size": 12345}
              ]
            }
        """.trimIndent()
        val info = UpdateChecker.parseRelease(json, "1.2.0")
        assertNotNull(info)
        assertEquals("1.3.0", info.versionName)
        assertEquals("https://github.com/plumbyte-dev/Velvet/releases/download/v1.3.0/Velvet-1.3.0.apk", info.apkUrl)
        assertEquals(12345L, info.apkSizeBytes)
        assertEquals("Search fixes\nSeek bar rework", info.notes)
    }

    @Test
    fun ignoresSameOrOlderRelease() {
        val json = """
            {"tag_name": "v1.2.0",
             "assets": [{"name": "Velvet-1.2.0.apk", "browser_download_url": "https://example.com/a.apk"}]}
        """.trimIndent()
        assertNull(UpdateChecker.parseRelease(json, "1.2.0"))
        assertNull(UpdateChecker.parseRelease(json, "1.3.0"))
    }

    @Test
    fun ignoresReleaseWithoutApkAsset() {
        val json = """
            {"tag_name": "v2.0.0",
             "assets": [{"name": "source.zip", "browser_download_url": "https://example.com/s.zip"}]}
        """.trimIndent()
        assertNull(UpdateChecker.parseRelease(json, "1.2.0"))
    }

    @Test
    fun ignoresApkAssetFromUntrustedHost() {
        val json = """
            {"tag_name": "v1.4.0",
             "assets": [
               {"name": "Velvet-1.4.0.apk", "browser_download_url": "https://evil.example/Velvet-1.4.0.apk"},
               {"name": "Velvet-1.4.0.apk", "browser_download_url": "http://github.com/plumbyte-dev/Velvet/releases/download/v1.4.0/Velvet-1.4.0.apk"},
               {"name": "Velvet-1.4.0.apk", "browser_download_url": "https://github.com/someone-else/Velvet/releases/download/v1.4.0/Velvet-1.4.0.apk"}
             ]}
        """.trimIndent()
        assertNull(UpdateChecker.parseRelease(json, "1.3.0"))
    }

    @Test
    fun malformedJsonIsIgnored() {
        assertNull(UpdateChecker.parseRelease("not json", "1.2.0"))
    }
}
