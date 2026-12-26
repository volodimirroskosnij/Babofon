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
  fun parseLatestRelease_extractsApkAndSha256FromApiAndStaticManifest() {
    val json = """
      {
        "tag_name": "v0.5.2",
        "name": "Babofon 0.5.2",
        "body": "- Multi-select accounts\n- Android 8+ support",
        "html_url": "https://github.com/volodimirroskosnij/Babofon/releases/tag/v0.5.2",
        "assets": [
          {
            "name": "babofon-v0.5.2.apk",
            "size": 3850240,
            "browser_download_url": "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.5.2/babofon-v0.5.2.apk"
          },
          {
            "name": "babofon-v0.5.2.apk.sha256",
            "size": 90,
            "browser_download_url": "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.5.2/babofon-v0.5.2.apk.sha256"
          }
        ]
      }
    """.trimIndent()

    val parsed = GitHubUpdateCodec.parseLatestRelease(json)
    assertNotNull(parsed)
    assertEquals("0.5.2", parsed!!.versionName)
    assertEquals("babofon-v0.5.2.apk", parsed.apkAssetName)
    assertEquals(3850240L, parsed.apkSizeBytes)
    assertEquals("https://github.com/volodimirroskosnij/Babofon/releases/download/v0.5.2/babofon-v0.5.2.apk", parsed.apkDownloadUrl)
    assertEquals("https://github.com/volodimirroskosnij/Babofon/releases/download/v0.5.2/babofon-v0.5.2.apk.sha256", parsed.sha256DownloadUrl)
  }

  @Test
  fun parseLatestRelease_rejectsUntrustedHostsMissingTagInvalidJsonAndClampsNegativeSize() {
    val evilJson = """
      {
        "tag_name": "v0.2.0",
        "assets": [
          { "name": "evil.apk", "size": -50, "browser_download_url": "https://evil.example.com/evil.apk" },
          { "name": "evil.apk.sha256", "browser_download_url": "https://evil.example.com/evil.apk.sha256" }
        ]
      }
    """.trimIndent()
    val parsed = GitHubUpdateCodec.parseLatestRelease(evilJson)
    assertNotNull(parsed)
    assertNull(parsed!!.apkDownloadUrl)
    assertNull(parsed.sha256DownloadUrl)

    assertNull(GitHubUpdateCodec.parseLatestRelease("""{"body":"no tag"}"""))
    assertNull(GitHubUpdateCodec.parseLatestRelease("<html>502 Bad Gateway</html>"))

    val negSizeJson = """
      {
        "tag_name": "V0.5.3",
        "assets": [
          { "name": "app.apk", "size": -100, "browser_download_url": "https://github.com/a/b/releases/download/v0.5.3/app.apk" },
          { "name": "sha256sums.txt", "browser_download_url": "https://github.com/a/b/releases/download/v0.5.3/sha256sums.txt" }
        ]
      }
    """.trimIndent()
    val negParsed = GitHubUpdateCodec.parseLatestRelease(negSizeJson)!!
    assertEquals("0.5.3", negParsed.versionName)
    assertEquals(0L, negParsed.apkSizeBytes)
    assertEquals("https://github.com/a/b/releases/download/v0.5.3/sha256sums.txt", negParsed.sha256DownloadUrl)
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
  fun versionComparison_handlesSemverPrereleasesPrefixesAndBuildMeta() {
    assertTrue(GitHubUpdateCodec.isNewerVersion("v0.2.0", "0.1.0"))
    assertTrue(GitHubUpdateCodec.isNewerVersion("0.10.0", "0.9.9"))
    assertTrue(GitHubUpdateCodec.isNewerVersion("1.0.0", "0.9.9"))
    assertTrue(GitHubUpdateCodec.isNewerVersion("0.5.0", "0.5.0-rc1"))
    assertTrue(GitHubUpdateCodec.isNewerVersion("1.0.0.1", "1.0.0"))
    assertTrue(GitHubUpdateCodec.isNewerVersion("V0.5.3+build9", "0.5.2"))

    assertFalse(GitHubUpdateCodec.isNewerVersion("v0.1.0", "0.1.0"))
    assertFalse(GitHubUpdateCodec.isNewerVersion("0.1.0-rc1", "0.1.0"))
    assertFalse(GitHubUpdateCodec.isNewerVersion("0.5.1", "0.5.2"))
    assertFalse(GitHubUpdateCodec.isNewerVersion("1.0.0", "1.0.0.0"))
  }

  @Test
  fun isAllowedGitHubUrl_blocksHostParserBypassVectors() {
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com/volodimirroskosnij/Babofon/releases/download/v0.3.0/babofon-v0.3.0.apk"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://api.github.com/repos/volodimirroskosnij/Babofon/releases/latest"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://raw.githubusercontent.com/volodimirroskosnij/Babofon/main/themes/manifest.json?cb=123"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://release-assets.githubusercontent.com/github-production-release-asset/123"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://objects.githubusercontent.com/github-production-release-asset-2e65be/123"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://codeload.github.com/a/b/zip/main"))
    assertTrue(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com:443/a/b"))

    // Bypass vectors
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com:443@evil.example/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com:x@evil.example/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com@evil.example/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://evil.example?.githubusercontent.com"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://evil.example#.githubusercontent.com"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://evil.example/.githubusercontent.com"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://-bad.githubusercontent.com/a"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://notgithub.com/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("http://github.com/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("ftp://github.com/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com:8443/app.apk"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com/a b"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl("https://github.com/a\nb"))
    assertFalse(GitHubUpdateCodec.isAllowedGitHubUrl(""))
  }

  @Test
  fun repoValidation_rejectsTraversalAndInvalidSlugs() {
    assertTrue(GitHubUpdateCodec.isValidRepoSlug(DEFAULT_GITHUB_REPO))
    assertEquals("https://github.com/$DEFAULT_GITHUB_REPO", DEFAULT_GITHUB_URL)
    assertTrue(GitHubUpdateCodec.isValidRepoSlug("babofon/babofon"))
    assertTrue(GitHubUpdateCodec.isValidRepoSlug("my_org-1/repo.name_2"))
    assertFalse(GitHubUpdateCodec.isValidRepoSlug("https://github.com/a/b"))
    assertFalse(GitHubUpdateCodec.isValidRepoSlug("../evil"))
    assertFalse(GitHubUpdateCodec.isValidRepoSlug("a/.."))
    assertFalse(GitHubUpdateCodec.isValidRepoSlug(".hidden/repo"))
    assertFalse(GitHubUpdateCodec.isValidRepoSlug("a/b/c"))
    assertFalse(GitHubUpdateCodec.isValidRepoSlug(""))
  }

  @Test
  fun extractSha256Token_enforcesExactFilenameMatchAndHexBoundaries() {
    // Regression tests for Bug F5
    val hashA = "A".repeat(64)
    val hashB = "b".repeat(64)
    val sha512 = "c".repeat(128)

    // Single-line bare hash or single-line filename works
    assertEquals(hashA.lowercase(), GitHubUpdateCodec.extractSha256Token("$hashA  babofon-v0.5.2.apk", "babofon-v0.5.2.apk"))
    assertEquals(hashA.lowercase(), GitHubUpdateCodec.extractSha256Token(hashA, "babofon-v0.5.2.apk"))

    // Multi-file sha256sums.txt matches exact filename (ignoring leading '*' and path prefix), NOT substring!
    val multiFile = """
      $hashA  *dist/my-app.apk
      $hashB  ./app.apk
    """.trimIndent()
    assertEquals(hashB, GitHubUpdateCodec.extractSha256Token(multiFile, "app.apk"))
    assertEquals(hashA.lowercase(), GitHubUpdateCodec.extractSha256Token(multiFile, "my-app.apk"))

    // Missing target in multi-file list returns null instead of falling back to line 1
    assertNull(GitHubUpdateCodec.extractSha256Token(multiFile, "other.apk"))

    // 128-char SHA-512 hash must NOT be truncated to 64 chars
    assertNull(GitHubUpdateCodec.extractSha256Token("$sha512  app.apk", "app.apk"))
    assertNull(GitHubUpdateCodec.extractSha256Token("not-a-hash  app.apk", "app.apk"))
    assertNull(GitHubUpdateCodec.extractSha256Token("", "app.apk"))
  }

  @Test
  fun summarizeChangelog_andThemeSyncSummary_produceConciseNotes() {
    val raw = "## Release\n\n• Added Ignore button\n• Fixed call screen\n• Line 3\n• Line 4\n• Line 5\n• Line 6"
    val concise5 = GitHubUpdateCodec.summarizeChangelog(raw, maxLines = 5)
    assertEquals("Release\n• Added Ignore button\n• Fixed call screen\n• Line 3\n• Line 4", concise5)

    val fullScrollable = GitHubUpdateCodec.summarizeChangelog(raw)
    assertTrue(fullScrollable.contains("• Line 6"))
    assertEquals("", GitHubUpdateCodec.summarizeChangelog("   \n\n  "))

    val truncated = GitHubUpdateCodec.summarizeChangelog("a".repeat(200), maxChars = 50)
    assertTrue(truncated.length <= 50)
    assertTrue(truncated.endsWith("…"))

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

    // Existing pack updated (no newly added pack IDs)
    assertEquals("• Оновлено теми: Новий рік", GitHubUpdateCodec.buildThemeSyncSummary(oldManifest, oldManifest, isUkrainian = true))
    assertEquals("• Updated themes: New Year", GitHubUpdateCodec.buildThemeSyncSummary(oldManifest, oldManifest, isUkrainian = false))

    // Explicit manifest changelog takes precedence
    val explicit = newManifest.copy(changelogUk = "### Оновлення\n• Святкові ефекти", changelogEn = "### Update\n• Festive effects")
    assertEquals("Оновлення\n• Святкові ефекти", GitHubUpdateCodec.buildThemeSyncSummary(oldManifest, explicit, isUkrainian = true))
    assertEquals("Update\n• Festive effects", GitHubUpdateCodec.buildThemeSyncSummary(oldManifest, explicit, isUkrainian = false))
  }
}
