package com.babofon.app.data.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateCodecTest {

  @Test
  fun parseLatestRelease_extractsApkAndSha256() {
    val json = """
      {
        "tag_name": "v0.2.0",
        "name": "Babofon 0.2.0",
        "body": "- Holiday themes\n- Android 8+ support",
        "html_url": "https://github.com/babofon/babofon/releases/tag/v0.2.0",
        "assets": [
          {
            "name": "babofon-release.apk",
            "size": 3850240,
            "browser_download_url": "https://github.com/babofon/babofon/releases/download/v0.2.0/babofon-release.apk"
          },
          {
            "name": "babofon-release.apk.sha256",
            "size": 90,
            "browser_download_url": "https://github.com/babofon/babofon/releases/download/v0.2.0/babofon-release.apk.sha256"
          }
        ]
      }
    """.trimIndent()

    val parsed = GitHubUpdateCodec.parseLatestRelease(json)
    assertNotNull(parsed)
    assertEquals("0.2.0", parsed!!.versionName)
    assertEquals("https://github.com/babofon/babofon/releases/download/v0.2.0/babofon-release.apk", parsed.apkDownloadUrl)
    assertEquals("https://github.com/babofon/babofon/releases/download/v0.2.0/babofon-release.apk.sha256", parsed.sha256DownloadUrl)
  }

  @Test
  fun parseLatestRelease_rejectsUntrustedHosts() {
    val json = """
      {
        "tag_name": "v0.2.0",
        "assets": [
          {
            "name": "evil.apk",
            "browser_download_url": "https://evil.example.com/evil.apk"
          }
        ]
      }
    """.trimIndent()
    val parsed = GitHubUpdateCodec.parseLatestRelease(json)
    assertNotNull(parsed)
    assertNull(parsed!!.apkDownloadUrl)
  }

  @Test
  fun versionComparison_handlesPrefixesAndPatchNumbers() {
    assertTrue(GitHubUpdateCodec.isNewerVersion("v0.2.0", "0.1.0"))
    assertTrue(GitHubUpdateCodec.isNewerVersion("1.0.0", "0.9.9"))
    assertFalse(GitHubUpdateCodec.isNewerVersion("v0.1.0", "0.1.0"))
    assertFalse(GitHubUpdateCodec.isNewerVersion("0.1.0-rc1", "0.1.0"))
  }

  @Test
  fun repoValidationAndShaExtraction_workCorrectly() {
    assertTrue(GitHubUpdateCodec.isValidRepoSlug(DEFAULT_GITHUB_REPO))
    assertEquals("https://github.com/$DEFAULT_GITHUB_REPO", DEFAULT_GITHUB_URL)
    assertTrue(GitHubUpdateCodec.isValidRepoSlug("babofon/babofon"))
    assertFalse(GitHubUpdateCodec.isValidRepoSlug("https://github.com/a/b"))
    assertFalse(GitHubUpdateCodec.isValidRepoSlug("../evil"))

    val hash = "a".repeat(64)
    val extracted = GitHubUpdateCodec.extractSha256Token("$hash  babofon-release.apk", "apk")
    assertEquals(hash, extracted)
  }
}
