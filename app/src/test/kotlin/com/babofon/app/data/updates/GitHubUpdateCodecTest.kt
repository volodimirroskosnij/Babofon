package com.babofon.app.data.updates

import com.babofon.app.ui.theme.RemoteManifestData
import com.babofon.app.ui.theme.RemoteThemePack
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
  fun parseLatestRelease_handlesJsonNullBodyAndMatchesApkShaAsset() {
    val json = """
      {
        "tag_name": "v0.3.0",
        "body": null,
        "assets": [
          {
            "name": "other.apk.sha256",
            "size": 90,
            "browser_download_url": "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.3.0/other.apk.sha256"
          },
          {
            "name": "babofon-v0.3.0.apk",
            "size": 2400000,
            "browser_download_url": "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.3.0/babofon-v0.3.0.apk"
          },
          {
            "name": "babofon-v0.3.0.apk.sha256",
            "size": 85,
            "browser_download_url": "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.3.0/babofon-v0.3.0.apk.sha256"
          }
        ]
      }
    """.trimIndent()
    val parsed = GitHubUpdateCodec.parseLatestRelease(json)
    assertNotNull(parsed)
    assertEquals("", parsed!!.changelog)
    assertEquals(
      "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.3.0/babofon-v0.3.0.apk.sha256",
      parsed.sha256DownloadUrl,
    )
  }

  @Test
  fun versionComparison_handlesPrefixesAndPatchNumbers() {
    assertTrue(GitHubUpdateCodec.isNewerVersion("v0.2.0", "0.1.0"))
    assertTrue(GitHubUpdateCodec.isNewerVersion("1.0.0", "0.9.9"))
    assertFalse(GitHubUpdateCodec.isNewerVersion("v0.1.0", "0.1.0"))
    assertFalse(GitHubUpdateCodec.isNewerVersion("0.1.0-rc1", "0.1.0"))
  }

  @Test
  fun isAllowedGitHubUrl_blocksHostParserBypassVectors() {
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com/volodimirroskosnij/Babofon/releases/download/v0.3.0/babofon-v0.3.0.apk"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://api.github.com/repos/volodimirroskosnij/Babofon/releases/latest"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://raw.githubusercontent.com/volodimirroskosnij/Babofon/main/themes/manifest.json?cb=123"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://release-assets.githubusercontent.com/github-production-release-asset/123"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://objects.githubusercontent.com/github-production-release-asset-2e65be/123"))

    // Bypass vectors that naive string slicing failed to block
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com:443@evil.example/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com:x@evil.example/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com@evil.example/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://evil.example?.githubusercontent.com"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://evil.example#.githubusercontent.com"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://evil.example/.githubusercontent.com"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://notgithub.com/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("http://github.com/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com:8443/app.apk"))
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

  @Test
  fun summarizeChangelog_andThemeSyncSummary_produceConciseNotes() {
    val raw = "## Release\n\n• Added Ignore button\n• Fixed call screen\n• Line 3\n• Line 4\n• Line 5\n• Line 6"
    val concise5 = GitHubUpdateCodec.summarizeChangelog(raw, maxLines = 5)
    assertEquals("Release\n• Added Ignore button\n• Fixed call screen\n• Line 3\n• Line 4", concise5)

    val fullScrollable = GitHubUpdateCodec.summarizeChangelog(raw)
    assertTrue(fullScrollable.contains("• Line 6"))

    val oldManifest = RemoteManifestData(
      packs = listOf(RemoteThemePack("new_year", "New Year", "Новий рік", "", "", "", "", "", "", "", "", "", "", "")),
    )
    val newManifest = RemoteManifestData(
      packs = oldManifest.packs + RemoteThemePack("frost_emerald", "Frosty Pine", "Морозна ялинка", "", "", "", "", "", "", "", "", "", "", ""),
      changelogUk = "",
      changelogEn = "",
    )
    assertEquals("• Додано теми: Морозна ялинка", GitHubUpdateCodec.buildThemeSyncSummary(oldManifest, newManifest, isUkrainian = true))
    assertEquals("• Added themes: Frosty Pine", GitHubUpdateCodec.buildThemeSyncSummary(oldManifest, newManifest, isUkrainian = false))
  }
}
