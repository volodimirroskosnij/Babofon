package com.babofon.app.data.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.babofon.app.ui.theme.RemoteThemePack
import com.babofon.app.ui.theme.ThemePackRegistry
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ReleaseCheckResult {
  data class UpdateAvailable(val release: GitHubReleaseInfo) : ReleaseCheckResult
  object UpToDate : ReleaseCheckResult
  data class Failed(val reason: String) : ReleaseCheckResult
}

sealed interface ResourceSyncResult {
  data class Updated(
    val summaryUk: String,
    val summaryEn: String,
  ) : ResourceSyncResult
  object NoChanges : ResourceSyncResult
  data class Failed(val reason: String) : ResourceSyncResult
}

sealed interface ApkDownloadResult {
  data class Ready(val apkUri: Uri) : ApkDownloadResult
  data class Failed(val reason: String) : ApkDownloadResult
}

@Singleton
class GitHubUpdateRepository @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private val repoScope = CoroutineScope(
    SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> },
  )
  private val themesFile: File by lazy {
    File(File(context.filesDir, "themes").apply { mkdirs() }, "remote_themes.json")
  }
  private val updatesDir: File by lazy {
    File(context.cacheDir, "updates").apply { mkdirs() }
  }

  private val _remoteThemePacks = MutableStateFlow<List<RemoteThemePack>>(emptyList())
  val remoteThemePacks: StateFlow<List<RemoteThemePack>> = _remoteThemePacks.asStateFlow()

  private val _remoteThemeCacheLoaded = MutableStateFlow(false)
  val remoteThemeCacheLoaded: StateFlow<Boolean> = _remoteThemeCacheLoaded.asStateFlow()

  init {
    repoScope.launch {
      _remoteThemePacks.value = loadCachedThemePacks()
      _remoteThemeCacheLoaded.value = true
    }
  }

  private fun loadCachedThemePacks(): List<RemoteThemePack> {
    if (!themesFile.exists()) return emptyList()
    return runCatching {
      ThemePackRegistry.parseRemotePacks(themesFile.readText(Charsets.UTF_8))
    }.getOrDefault(emptyList())
  }

  private fun currentPackageInfo(): PackageInfo? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.packageManager.getPackageInfo(
        context.packageName,
        PackageManager.PackageInfoFlags.of(0L),
      )
    } else {
      @Suppress("DEPRECATION")
      context.packageManager.getPackageInfo(context.packageName, 0)
    }
  }.getOrNull()

  fun installedVersionName(): String =
    currentPackageInfo()?.versionName ?: "0.3.0"

  fun isUpdatedOverExistingInstall(): Boolean =
    currentPackageInfo()?.let { it.lastUpdateTime > it.firstInstallTime } == true

  fun canRequestPackageInstalls(): Boolean =
    runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(true)

  fun createUnknownSourcesIntent(): Intent =
    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
      data = Uri.fromParts("package", context.packageName, null)
    }

  fun createInstallApkIntent(apkUri: Uri): Intent =
    Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(apkUri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

  suspend fun checkLatestAppRelease(repoSlug: String = DEFAULT_GITHUB_REPO): ReleaseCheckResult = withContext(Dispatchers.IO) {
    val cleanRepo = repoSlug.trim()
    if (!GitHubUpdateCodec.isValidRepoSlug(cleanRepo)) {
      return@withContext ReleaseCheckResult.Failed("Invalid GitHub repository format (expected owner/repo)")
    }
    val url = "https://api.github.com/repos/$cleanRepo/releases/latest"
    val bodyResult = fetchSmallText(url, maxBytes = 1024 * 1024, acceptHeader = "application/vnd.github+json")
    val jsonRaw = bodyResult.getOrElse { err ->
      return@withContext ReleaseCheckResult.Failed(err.message ?: "Network error")
    }
    val release = GitHubUpdateCodec.parseLatestRelease(jsonRaw)
      ?: return@withContext ReleaseCheckResult.Failed("Invalid release metadata from GitHub")
    val installed = installedVersionName()
    if (GitHubUpdateCodec.isNewerVersion(release.versionName, installed)) {
      ReleaseCheckResult.UpdateAvailable(release = release)
    } else {
      ReleaseCheckResult.UpToDate
    }
  }

  suspend fun fetchAndCacheThemePacks(repoSlug: String = DEFAULT_GITHUB_REPO): ResourceSyncResult = withContext(Dispatchers.IO) {
    val cleanRepo = repoSlug.trim()
    if (!GitHubUpdateCodec.isValidRepoSlug(cleanRepo)) {
      return@withContext ResourceSyncResult.Failed("Invalid GitHub repository format (expected owner/repo)")
    }
    val branches = listOf("main", "master")
    var lastError: String? = null
    val cacheBuster = System.currentTimeMillis()
    for (branch in branches) {
      val manifestUrl = "https://raw.githubusercontent.com/$cleanRepo/$branch/themes/manifest.json?cb=$cacheBuster"
      val res = fetchSmallText(manifestUrl, maxBytes = 512 * 1024, acceptHeader = "application/json")
      val raw = res.getOrNull()
      if (raw != null) {
        val parsed = ThemePackRegistry.parseRemoteManifestOrNull(raw)
        if (parsed == null) {
          lastError = "Invalid themes/manifest.json format"
          continue
        }
        val previous = if (themesFile.exists()) {
          runCatching { ThemePackRegistry.parseRemoteManifestOrNull(themesFile.readText(Charsets.UTF_8)) }.getOrNull()
        } else {
          null
        }
        val unchanged = (previous != null && parsed == previous) ||
          (previous == null && parsed.packs.isEmpty())
        if (unchanged) {
          return@withContext ResourceSyncResult.NoChanges
        }
        val summaryUk = GitHubUpdateCodec.buildThemeSyncSummary(previous, parsed, isUkrainian = true)
        val summaryEn = GitHubUpdateCodec.buildThemeSyncSummary(previous, parsed, isUkrainian = false)
        themesFile.writeText(raw, Charsets.UTF_8)
        _remoteThemePacks.value = parsed.packs
        return@withContext ResourceSyncResult.Updated(
          summaryUk = summaryUk,
          summaryEn = summaryEn,
        )
      } else {
        lastError = res.exceptionOrNull()?.message
      }
    }
    ResourceSyncResult.Failed(lastError ?: "Could not load themes/manifest.json from GitHub")
  }

  suspend fun downloadAndVerifyApk(
    release: GitHubReleaseInfo,
    onProgress: (Float) -> Unit = {},
  ): ApkDownloadResult = withContext(Dispatchers.IO) {
    val apkUrl = release.apkDownloadUrl
      ?: return@withContext ApkDownloadResult.Failed("Release contains no .apk asset")
    if (!GitHubUpdateCodec.isAllowedGitHubUrl(apkUrl)) {
      return@withContext ApkDownloadResult.Failed("Blocked non-GitHub download URL")
    }

    updatesDir.listFiles()?.forEach { it.delete() }
    val outFile = File(updatesDir, "babofon-update.apk")

    val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
      connectTimeout = 15_000
      readTimeout = 30_000
      instanceFollowRedirects = true
      setRequestProperty("User-Agent", "Babofon-Android/${installedVersionName()}")
    }
    try {
      val code = conn.responseCode
      if (code !in 200..299) {
        return@withContext ApkDownloadResult.Failed("HTTP $code while downloading APK")
      }
      if (!GitHubUpdateCodec.isAllowedGitHubUrl(conn.url.toString())) {
        return@withContext ApkDownloadResult.Failed("Blocked redirected non-GitHub URL")
      }
      val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
      val digest = MessageDigest.getInstance("SHA-256")
      var downloaded = 0L
      var lastReportedPct = -1

      conn.inputStream.use { input ->
        FileOutputStream(outFile).use { output ->
          val buffer = ByteArray(16 * 1024)
          while (true) {
            coroutineContext.ensureActive()
            val read = input.read(buffer)
            if (read == -1) break
            if (read == 0) continue
            output.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            downloaded += read
            if (total > 0L) {
              val fraction = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
              val pct = (fraction * 100f).toInt()
              if (pct != lastReportedPct) {
                lastReportedPct = pct
                onProgress(fraction)
              }
            }
          }
        }
      }

      if (downloaded == 0L || (total > 0L && downloaded != total)) {
        outFile.delete()
        return@withContext ApkDownloadResult.Failed("Incomplete APK download")
      }

      val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
      val shaUrl = release.sha256DownloadUrl
      if (!shaUrl.isNullOrBlank()) {
        if (!GitHubUpdateCodec.isAllowedGitHubUrl(shaUrl)) {
          outFile.delete()
          return@withContext ApkDownloadResult.Failed("Blocked untrusted checksum URL")
        }
        val shaText = fetchSmallText(shaUrl, maxBytes = 64 * 1024, acceptHeader = "text/plain").getOrNull()
        val expected = shaText?.let { GitHubUpdateCodec.extractSha256Token(it, release.apkAssetName ?: "apk") }
        if (expected == null || !expected.equals(actualSha, ignoreCase = true)) {
          outFile.delete()
          return@withContext ApkDownloadResult.Failed("APK SHA-256 verification failed")
        }
      }

      val providerUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
      ApkDownloadResult.Ready(apkUri = providerUri)
    } catch (ce: CancellationException) {
      outFile.delete()
      throw ce
    } catch (err: Exception) {
      outFile.delete()
      ApkDownloadResult.Failed(err.message ?: "APK download failed")
    } finally {
      conn.disconnect()
    }
  }

  private fun fetchSmallText(
    urlString: String,
    maxBytes: Int,
    acceptHeader: String,
  ): Result<String> = runCatching {
    require(GitHubUpdateCodec.isAllowedGitHubUrl(urlString)) { "Untrusted host URL" }
    val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
      connectTimeout = 10_000
      readTimeout = 15_000
      useCaches = false
      instanceFollowRedirects = true
      setRequestProperty("Accept", acceptHeader)
      setRequestProperty("Cache-Control", "no-cache")
      setRequestProperty("User-Agent", "Babofon-Android/${installedVersionName()}")
    }
    try {
      val code = conn.responseCode
      if (code !in 200..299) {
        error("HTTP $code")
      }
      require(GitHubUpdateCodec.isAllowedGitHubUrl(conn.url.toString())) { "Untrusted redirect URL" }
      val stream = conn.inputStream
      val bytes = stream.readNBytesCompat(maxBytes)
      String(bytes, Charsets.UTF_8)
    } finally {
      conn.disconnect()
    }
  }

  private fun java.io.InputStream.readNBytesCompat(maxBytes: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8 * 1024)
    var total = 0
    while (true) {
      val r = read(buf)
      if (r == -1) break
      if (r == 0) continue
      if (total + r > maxBytes) error("Response too large")
      out.write(buf, 0, r)
      total += r
    }
    return out.toByteArray()
  }
}
