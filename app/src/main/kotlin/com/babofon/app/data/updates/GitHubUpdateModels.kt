package com.babofon.app.data.updates

import androidx.compose.runtime.Immutable
import com.babofon.app.ui.theme.RemoteManifestData
import org.json.JSONObject
import java.net.URI
import java.net.URL
import java.util.Locale

const val DEFAULT_GITHUB_REPO = "volodimirroskosnij/Babofon"
const val DEFAULT_GITHUB_URL = "https://github.com/$DEFAULT_GITHUB_REPO"

@Immutable
data class GitHubReleaseInfo(
  val versionName: String,
  val changelog: String,
  val apkDownloadUrl: String?,
  val apkSizeBytes: Long,
  val sha256DownloadUrl: String?,
  val apkAssetName: String? = null,
)

object GitHubUpdateCodec {

  private val REPO_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
  private val ALLOWED_GITHUB_HOSTS = setOf(
    "github.com",
    "api.github.com",
    "raw.githubusercontent.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "codeload.github.com",
  )
  private val DNS_LABEL_REGEX = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?$")

  private fun JSONObject.optCleanString(key: String): String =
    if (isNull(key)) "" else optString(key).trim()

  fun isValidRepoSlug(repo: String): Boolean {
    val clean = repo.trim()
    if (clean.contains("..") || clean.startsWith(".") || clean.endsWith(".")) return false
    return REPO_REGEX.matches(clean)
  }

  fun isAllowedGitHubUrl(url: String): Boolean {
    val clean = url.trim()
    if (clean.isEmpty() || clean.any { it.isISOControl() || it.isWhitespace() }) return false
    val uri = runCatching { URI(clean) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.rawUserInfo != null || uri.userInfo != null) return false
    if (uri.port != -1 && uri.port != 443) return false
    val uriHost = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
    val parsedUrl = runCatching { URL(clean) }.getOrNull() ?: return false
    val urlHost = parsedUrl.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
    if (uriHost.isEmpty() || uriHost != urlHost) return false
    if (uriHost in ALLOWED_GITHUB_HOSTS) return true
    if (uriHost.endsWith(".githubusercontent.com")) {
      val prefix = uriHost.removeSuffix(".githubusercontent.com")
      val labels = prefix.split('.')
      return labels.isNotEmpty() && labels.all { DNS_LABEL_REGEX.matches(it) }
    }
    return false
  }

  fun parseLatestRelease(jsonRaw: String): GitHubReleaseInfo? = runCatching {
    val root = JSONObject(jsonRaw)
    val tag = root.optCleanString("tag_name")
    if (tag.isEmpty()) return@runCatching null
    val version = normalizeVersion(tag)
    val body = root.optCleanString("body")

    val assets = root.optJSONArray("assets")
    var apkUrl: String? = null
    var apkAssetName: String? = null
    var apkSize = 0L
    val shaCandidates = ArrayList<Pair<String, String>>()
    if (assets != null) {
      for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val assetName = asset.optCleanString("name")
        val downloadUrl = asset.optCleanString("browser_download_url")
        if (!isAllowedGitHubUrl(downloadUrl)) continue
        if (assetName.endsWith(".apk", ignoreCase = true) && apkUrl == null) {
          apkUrl = downloadUrl
          apkAssetName = assetName
          apkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
        } else if (
          assetName.endsWith(".sha256", ignoreCase = true) ||
          assetName.equals("sha256sums.txt", ignoreCase = true)
        ) {
          shaCandidates.add(assetName to downloadUrl)
        }
      }
    }
    val shaUrl = if (apkAssetName != null) {
      shaCandidates.firstOrNull { (name, _) ->
        name.equals("$apkAssetName.sha256", ignoreCase = true) || name.contains(apkAssetName, ignoreCase = true)
      }?.second ?: shaCandidates.firstOrNull()?.second
    } else {
      shaCandidates.firstOrNull()?.second
    }

    GitHubReleaseInfo(
      versionName = version,
      changelog = body,
      apkDownloadUrl = apkUrl,
      apkSizeBytes = apkSize,
      sha256DownloadUrl = shaUrl,
      apkAssetName = apkAssetName,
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

  private val SHA256_TOKEN_REGEX = Regex("(?<![A-Fa-f0-9])[A-Fa-f0-9]{64}(?![A-Fa-f0-9])")

  fun extractSha256Token(rawText: String, targetFileName: String? = null): String? {
    val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return null
    val targetClean = targetFileName?.trim()?.substringAfterLast('/')?.ifEmpty { null }
    val matchingLine = if (targetClean != null) {
      lines.firstOrNull { line ->
        val tokens = line.split(Regex("\\s+")).drop(1)
        tokens.any { token ->
          val normalized = token.removePrefix("*").substringAfterLast('/')
          normalized.equals(targetClean, ignoreCase = true)
        }
      } ?: if (lines.size == 1) lines.first() else null
    } else {
      if (lines.size == 1) lines.first() else lines.firstOrNull()
    } ?: return null
    val hex = SHA256_TOKEN_REGEX.find(matchingLine)?.value ?: return null
    return hex.lowercase(Locale.ROOT)
  }

  fun summarizeChangelog(raw: String, maxLines: Int = 15, maxChars: Int = 1_200): String {
    val cleanedLines = raw.lines()
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .map { line ->
        line.removePrefix("### ").removePrefix("## ").removePrefix("# ").trim()
      }
      .filter { it.isNotEmpty() }
    if (cleanedLines.isEmpty()) return ""
    val picked = cleanedLines.take(maxLines).joinToString("\n")
    return if (picked.length > maxChars) {
      picked.take(maxChars - 1).trimEnd() + "…"
    } else {
      picked
    }
  }

  fun buildThemeSyncSummary(
    previous: RemoteManifestData?,
    updated: RemoteManifestData,
    isUkrainian: Boolean,
  ): String {
    val explicit = (if (isUkrainian) updated.changelogUk else updated.changelogEn).trim()
    if (explicit.isNotEmpty()) {
      return summarizeChangelog(explicit)
    }
    val oldIds = previous?.packs?.map { it.id }?.toSet().orEmpty()
    val added = updated.packs.filter { it.id !in oldIds }
    val targetList = added.ifEmpty { updated.packs }
    val names = targetList.joinToString(", ") { if (isUkrainian) it.titleUk else it.titleEn }
    return if (isUkrainian) {
      if (added.isNotEmpty()) "• Додано теми: $names" else "• Оновлено теми: $names"
    } else {
      if (added.isNotEmpty()) "• Added themes: $names" else "• Updated themes: $names"
    }
  }
}
