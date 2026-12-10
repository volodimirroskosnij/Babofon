package com.babofon.app.data.updates

import androidx.compose.runtime.Immutable
import org.json.JSONObject

const val DEFAULT_GITHUB_REPO = "https://github.com/volodimirroskosnij/Babofon"
const val DEFAULT_GITHUB_URL = "https://github.com/$DEFAULT_GITHUB_REPO"

@Immutable
data class GitHubReleaseInfo(
  val tagName: String,
  val versionName: String,
  val releaseName: String,
  val changelog: String,
  val htmlUrl: String,
  val apkDownloadUrl: String?,
  val apkSizeBytes: Long,
  val sha256DownloadUrl: String?,
)

object GitHubUpdateCodec {

  private val REPO_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

  fun isValidRepoSlug(repo: String): Boolean {
    val clean = repo.trim()
    if (clean.contains("..") || clean.startsWith(".") || clean.endsWith(".")) return false
    return REPO_REGEX.matches(clean)
  }

  fun isAllowedGitHubUrl(url: String): Boolean {
    val clean = url.trim()
    if (!clean.startsWith("https://")) return false
    val host = clean.removePrefix("https://").substringBefore('/').substringBefore(':').lowercase()
    return host == "github.com" ||
      host == "api.github.com" ||
      host == "raw.githubusercontent.com" ||
      host == "objects.githubusercontent.com" ||
      host == "release-assets.githubusercontent.com" ||
      host.endsWith(".githubusercontent.com")
  }

  fun parseLatestRelease(jsonRaw: String): GitHubReleaseInfo? = runCatching {
    val root = JSONObject(jsonRaw)
    val tag = root.optString("tag_name").trim()
    if (tag.isEmpty()) return@runCatching null
    val version = normalizeVersion(tag)
    val name = root.optString("name").trim().ifBlank { tag }
    val body = root.optString("body").trim()
    val htmlUrl = root.optString("html_url").trim()

    val assets = root.optJSONArray("assets")
    var apkUrl: String? = null
    var apkSize = 0L
    var shaUrl: String? = null
    if (assets != null) {
      for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val assetName = asset.optString("name").trim()
        val downloadUrl = asset.optString("browser_download_url").trim()
        if (!isAllowedGitHubUrl(downloadUrl)) continue
        if (assetName.endsWith(".apk", ignoreCase = true) && apkUrl == null) {
          apkUrl = downloadUrl
          apkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
        } else if (
          (assetName.endsWith(".sha256", ignoreCase = true) || assetName.equals("sha256sums.txt", ignoreCase = true)) &&
          shaUrl == null
        ) {
          shaUrl = downloadUrl
        }
      }
    }

    GitHubReleaseInfo(
      tagName = tag,
      versionName = version,
      releaseName = name,
      changelog = body,
      htmlUrl = htmlUrl,
      apkDownloadUrl = apkUrl,
      apkSizeBytes = apkSize,
      sha256DownloadUrl = shaUrl,
    )
  }.getOrNull()

  fun normalizeVersion(raw: String): String =
    raw.trim().removePrefix("v").removePrefix("V")

  fun isNewerVersion(candidate: String, current: String): Boolean {
    val candParts = parseVersionNumbers(candidate)
    val currParts = parseVersionNumbers(current)
    val maxLen = maxOf(candParts.size, currParts.size)
    for (i in 0 until maxLen) {
      val c = candParts.getOrElse(i) { 0 }
      val cur = currParts.getOrElse(i) { 0 }
      if (c != cur) return c > cur
    }
    val candPre = normalizeVersion(candidate).contains('-')
    val currPre = normalizeVersion(current).contains('-')
    return !candPre && currPre
  }

  private fun parseVersionNumbers(raw: String): List<Int> {
    val core = normalizeVersion(raw).substringBefore('-').substringBefore('+')
    return core.split('.')
      .map { seg -> seg.filter { it.isDigit() }.toIntOrNull() ?: 0 }
      .ifEmpty { listOf(0) }
  }

  fun extractSha256Token(rawText: String, targetFileName: String? = null): String? {
    val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val matchingLine = if (!targetFileName.isNullOrBlank()) {
      lines.firstOrNull { it.contains(targetFileName, ignoreCase = true) } ?: lines.firstOrNull()
    } else {
      lines.firstOrNull()
    } ?: return null
    val hex = Regex("[A-Fa-f0-9]{64}").find(matchingLine)?.value ?: return null
    return hex.lowercase()
  }
}
