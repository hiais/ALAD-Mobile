package com.alad.app.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {

    @Test
    fun normalizeAndCompareVersions_handlesPrefixesAndDevSuffix() {
        assertEquals("1.3.2", AppUpdateChecker.normalizeVersion("v1.3.2"))
        assertEquals("1.3.2", AppUpdateChecker.normalizeVersion("V1.3.2-dev"))
        assertTrue(AppUpdateChecker.compareVersions("v1.3.3", "1.3.2-dev") > 0)
        assertTrue(AppUpdateChecker.compareVersions("v1.3.10", "1.3.2") > 0)
        assertEquals(0, AppUpdateChecker.compareVersions("v1.3.2", "1.3.2-dev"))
        assertTrue(AppUpdateChecker.compareVersions("v1.3.1", "1.3.2") < 0)
    }

    @Test
    fun shouldNotifyUpdate_respectsSkippedTagUnlessManual() {
        assertTrue(
            AppUpdateChecker.shouldNotifyUpdate(
                candidateTag = "v1.4.0",
                currentVersionName = "1.3.2",
                skippedTag = "",
                ignoreSkipped = false
            )
        )
        assertFalse(
            AppUpdateChecker.shouldNotifyUpdate(
                candidateTag = "v1.4.0",
                currentVersionName = "1.3.2",
                skippedTag = "v1.4.0",
                ignoreSkipped = false
            )
        )
        assertTrue(
            AppUpdateChecker.shouldNotifyUpdate(
                candidateTag = "v1.4.0",
                currentVersionName = "1.3.2",
                skippedTag = "v1.4.0",
                ignoreSkipped = true
            )
        )
        assertFalse(
            AppUpdateChecker.shouldNotifyUpdate(
                candidateTag = "v1.3.2",
                currentVersionName = "1.3.2",
                skippedTag = "",
                ignoreSkipped = true
            )
        )
    }

    @Test
    fun shouldAutoCheck_respectsEnabledFlagAnd24HourInterval() {
        val now = 1_700_000_000_000L
        assertFalse(AppUpdateChecker.shouldAutoCheck(false, 0L, now))
        assertFalse(AppUpdateChecker.shouldAutoCheck(false, now - AppUpdateChecker.AUTO_CHECK_INTERVAL_MS, now))
        assertTrue(AppUpdateChecker.shouldAutoCheck(true, 0L, now))
        assertFalse(AppUpdateChecker.shouldAutoCheck(true, now - 10_000L, now))
        assertTrue(AppUpdateChecker.shouldAutoCheck(true, now - AppUpdateChecker.AUTO_CHECK_INTERVAL_MS, now))
    }

    @Test
    fun parseLatestRelease_selectsAladApkAndDigest() {
        val digest = "a".repeat(64)
        val json = """
            {
              "tag_name": "v1.3.3",
              "draft": false,
              "prerelease": false,
              "body": "Bug fixes and improvements",
              "html_url": "https://github.com/hiais/ALAD-Mobile/releases/tag/v1.3.3",
              "assets": [
                {
                  "name": "other.apk",
                  "browser_download_url": "https://example.com/other.apk",
                  "size": 100
                },
                {
                  "name": "ALAD-Plus-v1.3.3.apk",
                  "browser_download_url": "https://example.com/ALAD-Plus-v1.3.3.apk",
                  "size": 12345678,
                  "digest": "sha256:$digest"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateChecker.parseLatestRelease(json)
        assertNotNull(release)
        assertEquals("v1.3.3", release!!.tagName)
        assertEquals("1.3.3", release.versionName)
        assertEquals("ALAD-Plus-v1.3.3.apk", release.apkName)
        assertEquals(12345678L, release.apkSizeBytes)
        assertEquals(digest, release.sha256Hex)
    }

    @Test
    fun parseLatestRelease_ignoresDraftPrereleaseAndMissingApk() {
        assertNull(AppUpdateChecker.parseLatestRelease("""{"tag_name":"v1.4.0","draft":true,"assets":[]}"""))
        assertNull(AppUpdateChecker.parseLatestRelease("""{"tag_name":"v1.4.0","prerelease":true,"assets":[]}"""))
        assertNull(AppUpdateChecker.parseLatestRelease("""{"tag_name":"v1.4.0","assets":[{"name":"notes.txt","browser_download_url":"https://x"}]}"""))
        assertNull(AppUpdateChecker.parseLatestRelease("""{"tag_name":"v1.4.0","assets":[{"name":"ALAD-Plus-v1.4.0.apk","browser_download_url":"http://insecure.example/app.apk"}]}"""))
        assertNull(AppUpdateChecker.parseLatestRelease("not json"))
    }

    @Test
    fun parseRedirectTag_andBuildFallbackRelease_workWithoutApi() {
        assertEquals(
            "v1.3.1",
            AppUpdateChecker.parseRedirectTag("https://github.com/hiais/ALAD-Mobile/releases/tag/v1.3.1")
        )
        assertEquals(
            "v1.3.2",
            AppUpdateChecker.parseRedirectTag("/hiais/ALAD-Mobile/releases/tag/v1.3.2?foo=bar")
        )
        assertNull(AppUpdateChecker.parseRedirectTag("https://github.com/hiais/ALAD-Mobile/releases/latest"))
        assertNull(AppUpdateChecker.parseRedirectTag(null))

        val fallback = AppUpdateChecker.buildFallbackRelease("v1.3.1")
        assertEquals("v1.3.1", fallback.tagName)
        assertEquals("1.3.1", fallback.versionName)
        assertEquals("ALAD-Plus-v1.3.1.apk", fallback.apkName)
        assertEquals(
            "https://github.com/hiais/ALAD-Mobile/releases/download/v1.3.1/ALAD-Plus-v1.3.1.apk",
            fallback.apkUrl
        )
    }

    @Test
    fun formatReleaseNotesForDisplay_stripsMarkdownAndFullChangelog() {
        val raw = """
            ### Added
            - Add **SHA-256** verification for `ALAD-Plus`
            * Fallback to redirect

            **Full Changelog**: https://github.com/hiais/ALAD-Mobile/compare/v1.3.1...v1.3.2
        """.trimIndent()
        val expected = """
            Added
            • Add SHA-256 verification for ALAD-Plus
            • Fallback to redirect
        """.trimIndent()
        assertEquals(expected, AppUpdateChecker.formatReleaseNotesForDisplay(raw))
    }
}
