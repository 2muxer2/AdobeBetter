package com.adobebetter.app.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseParserTest {

    private val sampleJson = """
        {
          "tag_name": "v1.4.2",
          "name": "AdobeBetter 1.4.2",
          "body": "- Faster PDF previews\n- Czech & Russian typography improvements",
          "html_url": "https://github.com/2muxer2/AdobeBetter/releases/tag/v1.4.2",
          "draft": false,
          "prerelease": false,
          "published_at": "2026-12-01T12:00:00Z",
          "assets": [
            {
              "name": "checksums.txt",
              "browser_download_url": "https://example.com/checksums.txt",
              "size": 512,
              "content_type": "text/plain"
            },
            {
              "name": "AdobeBetter-v1.4.2-arm64-v8a.apk",
              "browser_download_url": "https://example.com/app-arm64.apk",
              "size": 14500000,
              "content_type": "application/vnd.android.package-archive"
            },
            {
              "name": "AdobeBetter-v1.4.2-universal.apk",
              "browser_download_url": "https://example.com/app-universal.apk",
              "size": 21500000,
              "content_type": "application/vnd.android.package-archive"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesReleaseAndPicksMatchingAbiOrUniversalApk() {
        val release = GitHubReleaseParser.parseRelease(sampleJson)
        assertEquals("v1.4.2", release.tagName)
        assertEquals(3, release.assets.size)

        val arm64Eval = GitHubReleaseParser.evaluateRelease(
            release = release,
            currentVersionName = "1.0.0",
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
        )
        assertTrue(arm64Eval is UpdateCheckResult.UpdateAvailable)
        val avail = arm64Eval as UpdateCheckResult.UpdateAvailable
        assertEquals("AdobeBetter-v1.4.2-arm64-v8a.apk", avail.apkAsset?.name)

        val x86Eval = GitHubReleaseParser.evaluateRelease(
            release = release,
            currentVersionName = "1.0.0",
            supportedAbis = listOf("x86_64")
        ) as UpdateCheckResult.UpdateAvailable
        assertEquals("AdobeBetter-v1.4.2-universal.apk", x86Eval.apkAsset?.name)
    }

    @Test
    fun reportsUpToDateWhenVersionMatchesOrIsNewer() {
        val release = GitHubReleaseParser.parseRelease(sampleJson)
        assertTrue(
            GitHubReleaseParser.evaluateRelease(release, "1.4.2") is UpdateCheckResult.UpToDate
        )
        assertTrue(
            GitHubReleaseParser.evaluateRelease(release, "2.0.0") is UpdateCheckResult.UpToDate
        )
    }

    @Test
    fun handlesReleaseWithoutApkAsset() {
        val noApkJson = """
            {
              "tag_name": "v2.0.0",
              "name": "v2.0.0",
              "body": "Source only",
              "assets": [
                { "name": "source.tar.gz", "browser_download_url": "https://example.com/src.tar.gz", "size": 1000 }
              ]
            }
        """.trimIndent()
        val release = GitHubReleaseParser.parseRelease(noApkJson)
        val eval = GitHubReleaseParser.evaluateRelease(release, "1.0.0")
        assertTrue(eval is UpdateCheckResult.UpdateAvailable)
        val avail = eval as UpdateCheckResult.UpdateAvailable
        assertNotNull(avail.release)
        assertNull(avail.apkAsset)
    }
}
