package com.babofon.app.data.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.babofon.app.core.di.ApplicationScope
import com.babofon.app.core.di.IoDispatcher
import com.babofon.app.ui.theme.RemoteThemePack
import com.babofon.app.ui.theme.ThemePackRegistry
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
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
  @ApplicationScope private val repoScope: CoroutineScope,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
  companion object {
    private const val MAX_REDIRECT_HOPS = 5
    private const val MAX_APK_BYTES = 80L * 1024L * 1024L
  }

  private val themesFile: File by lazy {
    File(File(context.filesDir, "themes").apply { mkdirs() }, "remote_themes.json")
  }
  private val updatesDir: File by lazy {
    File(context.cacheDir, "updates").apply { mkdirs() }
  }
  private val updatesStagingDir: File by lazy {
    File(context.cacheDir, "updates_staging").apply { mkdirs() }
  }
  private val apkMutex = Mutex()
  private val themesMutex = Mutex()

  private val _remoteThemePacks = MutableStateFlow<List<RemoteThemePack>>(emptyList())
  val remoteThemePacks: StateFlow<List<RemoteThemePack>> = _remoteThemePacks.asStateFlow()

  private val _remoteThemeCacheLoaded = MutableStateFlow(false)
  val remoteThemeCacheLoaded: StateFlow<Boolean> = _remoteThemeCacheLoaded.asStateFlow()

  init {
    repoScope.launch(ioDispatcher) {
      themesMutex.withLock {
        _remoteThemePacks.value = loadCachedThemePacks()
        _remoteThemeCacheLoaded.value = true
      }
    }
  }

  private fun loadCachedThemePacks(): List<RemoteThemePack> {
    if (!themesFile.exists()) return emptyList()
    return runCatching {
      ThemePackRegistry.parseRemotePacks(themesFile.readText(Charsets.UTF_8))
    }.getOrDefault(emptyList())
  }

  private fun writeThemesAtomically(raw: String) {
    val parent = themesFile.parentFile ?: return
    parent.mkdirs()
    val tmp = File(parent, "${themesFile.name}.tmp")
    tmp.writeText(raw, Charsets.UTF_8)
    if (!tmp.renameTo(themesFile)) {
      themesFile.writeText(raw, Charsets.UTF_8)
      tmp.delete()
    }
  }

  private fun currentPackageInfo(withSignatures: Boolean = false): PackageInfo? = runCatching {
    val flags = if (withSignatures) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
      } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
      }
    } else {
      0
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.packageManager.getPackageInfo(
        context.packageName,
        PackageManager.PackageInfoFlags.of(flags.toLong()),
      )
    } else {
      @Suppress("DEPRECATION")
      context.packageManager.getPackageInfo(context.packageName, flags)
    }
  }.getOrNull()

  private fun archivePackageInfo(apkFile: File): PackageInfo? = runCatching {
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      PackageManager.GET_SIGNING_CERTIFICATES
    } else {
      @Suppress("DEPRECATION")
      PackageManager.GET_SIGNATURES
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.packageManager.getPackageArchiveInfo(
        apkFile.absolutePath,
        PackageManager.PackageInfoFlags.of(flags.toLong()),
      )
    } else {
      @Suppress("DEPRECATION")
      context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
    }
  }.getOrNull()

  private fun packageLongVersionCode(info: PackageInfo): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      info.longVersionCode
    } else {
      @Suppress("DEPRECATION")
      info.versionCode.toLong()
    }

  private fun signingCertSha256Set(info: PackageInfo): Set<String> {
    val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val signingInfo = info.signingInfo ?: return emptySet()
      if (signingInfo.hasMultipleSigners()) {
        signingInfo.apkContentsSigners
      } else {
        signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
      }
    } else {
      @Suppress("DEPRECATION")
      info.signatures
    } ?: return emptySet()

    val digest = MessageDigest.getInstance("SHA-256")
    return signatures.mapNotNullTo(HashSet()) { sig ->
      runCatching {
        digest.reset()
        digest.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
      }.getOrNull()
    }
  }

  private fun verifyDownloadedApk(apkFile: File): String? {
    val installed = currentPackageInfo(withSignatures = true)
      ?: return "Cannot inspect installed package signature"
    val archive = archivePackageInfo(apkFile)
      ?: return "Downloaded file is not a valid Android APK"
    if (archive.packageName != context.packageName) {
      return "APK package name mismatch"
    }
    val installedCode = packageLongVersionCode(installed)
    val archiveCode = packageLongVersionCode(archive)
    if (archiveCode <= installedCode) {
      return "APK version code is not newer than installed version"
    }
    val installedCerts = signingCertSha256Set(installed)
    val archiveCerts = signingCertSha256Set(archive)
    if (installedCerts.isEmpty() || archiveCerts.isEmpty() || installedCerts != archiveCerts) {
      return "APK signing certificate mismatch"
    }
    return null
  }

  suspend fun findVerifiedCachedApkUri(): Uri? = withContext(ioDispatcher) {
    apkMutex.withLock {
      val cached = File(updatesDir, "babofon-update.apk")
      if (!cached.isFile || cached.length() <= 0L) return@withLock null
      val verifyError = verifyDownloadedApk(cached)
      if (verifyError != null) {
        cached.delete()
        return@withLock null
      }
      runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", cached)
      }.getOrNull()
    }
  }

  fun installedVersionName(): String =
    currentPackageInfo()?.versionName ?: "0.5.3"

  fun installedVersionCode(): Long =
    currentPackageInfo()?.let { packageLongVersionCode(it) } ?: 503L

  fun isUpdatedOverExistingInstall(): Boolean =
    currentPackageInfo()?.let { it.lastUpdateTime > it.firstInstallTime } == true

  fun canRequestPackageInstalls(): Boolean =
    runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(true)

  fun createUnknownSourcesIntent(): Intent =
    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
      data = Uri.fromParts("package", context.packageName, null)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

  fun createInstallApkIntent(apkUri: Uri): Intent =
    Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(apkUri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

  suspend fun checkLatestAppRelease(repoSlug: String = DEFAULT_GITHUB_REPO): ReleaseCheckResult = withContext(ioDispatcher) {
    val cleanRepo = repoSlug.trim()
    if (!GitHubUpdateCodec.isValidRepoSlug(cleanRepo)) {
      return@withContext ReleaseCheckResult.Failed("Invalid GitHub repository format (expected owner/repo)")
    }
    // Primary: static releases/latest.json via raw.githubusercontent.com CDN (no 60 req/hr API rate limit)
    val cacheBuster = System.currentTimeMillis()
    val rawUrl = "https://raw.githubusercontent.com/$cleanRepo/main/releases/latest.json?cb=$cacheBuster"
    val rawResult = fetchSmallText(rawUrl, maxBytes = 256 * 1024, acceptHeader = "application/json")
    val staticRelease = rawResult.getOrNull()
      ?.let(GitHubUpdateCodec::parseLatestRelease)
      ?.takeIf { !it.apkDownloadUrl.isNullOrBlank() && !it.sha256DownloadUrl.isNullOrBlank() }

    // Safety fallback: official GitHub REST API if static manifest is temporarily unavailable or invalid
    val release = staticRelease ?: run {
      val apiUrl = "https://api.github.com/repos/$cleanRepo/releases/latest"
      val apiResult = fetchSmallText(apiUrl, maxBytes = 1024 * 1024, acceptHeader = "application/vnd.github+json")
      apiResult.getOrNull()?.let(GitHubUpdateCodec::parseLatestRelease)
        ?: return@withContext ReleaseCheckResult.Failed(
          apiResult.exceptionOrNull()?.message
            ?: rawResult.exceptionOrNull()?.message
            ?: "Invalid release metadata from GitHub",
        )
    }

    val installed = installedVersionName()
    if (GitHubUpdateCodec.isNewerVersion(release.versionName, installed)) {
      ReleaseCheckResult.UpdateAvailable(release = release)
    } else {
      ReleaseCheckResult.UpToDate
    }
  }

  suspend fun fetchAndCacheThemePacks(repoSlug: String = DEFAULT_GITHUB_REPO): ResourceSyncResult = withContext(ioDispatcher) {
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
        return@withContext themesMutex.withLock {
          val previous = if (themesFile.exists()) {
            runCatching { ThemePackRegistry.parseRemoteManifestOrNull(themesFile.readText(Charsets.UTF_8)) }.getOrNull()
          } else {
            null
          }
          val unchanged = (previous != null && parsed == previous) ||
            (previous == null && parsed.packs.isEmpty())
          if (unchanged) {
            return@withLock ResourceSyncResult.NoChanges
          }
          val summaryUk = GitHubUpdateCodec.buildThemeSyncSummary(previous, parsed, isUkrainian = true)
          val summaryEn = GitHubUpdateCodec.buildThemeSyncSummary(previous, parsed, isUkrainian = false)
          writeThemesAtomically(raw)
          _remoteThemePacks.value = parsed.packs
          ResourceSyncResult.Updated(
            summaryUk = summaryUk,
            summaryEn = summaryEn,
          )
        }
      } else {
        lastError = res.exceptionOrNull()?.message
      }
    }
    ResourceSyncResult.Failed(lastError ?: "Could not load themes/manifest.json from GitHub")
  }

  suspend fun downloadAndVerifyApk(
    release: GitHubReleaseInfo,
    onProgress: (Float) -> Unit = {},
  ): ApkDownloadResult = withContext(ioDispatcher) {
    val apkUrl = release.apkDownloadUrl
      ?: return@withContext ApkDownloadResult.Failed("Release contains no .apk asset")
    if (!GitHubUpdateCodec.isAllowedGitHubUrl(apkUrl)) {
      return@withContext ApkDownloadResult.Failed("Blocked non-GitHub download URL")
    }
    val shaUrl = release.sha256DownloadUrl
    if (shaUrl.isNullOrBlank()) {
      return@withContext ApkDownloadResult.Failed("Release is missing required SHA-256 checksum")
    }
    if (!GitHubUpdateCodec.isAllowedGitHubUrl(shaUrl)) {
      return@withContext ApkDownloadResult.Failed("Blocked untrusted checksum URL")
    }
    if (release.apkSizeBytes > MAX_APK_BYTES) {
      return@withContext ApkDownloadResult.Failed("APK exceeds safe size limit")
    }

    apkMutex.withLock {
      updatesStagingDir.mkdirs()
      updatesStagingDir.listFiles()?.forEach { it.delete() }
      val tmpFile = File(updatesStagingDir, "babofon-update.apk.tmp")

      var conn: HttpURLConnection? = null
      try {
        conn = openValidatedConnection(
          urlString = apkUrl,
          connectTimeoutMs = 15_000,
          readTimeoutMs = 30_000,
          acceptHeader = "application/octet-stream",
        )
        val code = conn.responseCode
        if (code !in 200..299) {
          return@withContext ApkDownloadResult.Failed("HTTP $code while downloading APK")
        }
        val declaredLength = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
        if (declaredLength > MAX_APK_BYTES) {
          return@withContext ApkDownloadResult.Failed("APK exceeds safe size limit")
        }

        val digest = MessageDigest.getInstance("SHA-256")
        var downloaded = 0L
        var exceededLimit = false

        conn.inputStream.use { input ->
          FileOutputStream(tmpFile).use { output ->
            val buffer = ByteArray(16 * 1024)
            var lastReportedPct = -1
            while (true) {
              coroutineContext.ensureActive()
              val read = input.read(buffer)
              if (read == -1) break
              if (read == 0) continue
              downloaded += read
              if (downloaded > MAX_APK_BYTES) {
                exceededLimit = true
                break
              }
              output.write(buffer, 0, read)
              digest.update(buffer, 0, read)
              if (declaredLength > 0L) {
                val fraction = (downloaded.toFloat() / declaredLength.toFloat()).coerceIn(0f, 1f)
                val pct = (fraction * 100f).toInt()
                if (pct != lastReportedPct) {
                  lastReportedPct = pct
                  onProgress(fraction)
                }
              }
            }
          }
        }

        if (exceededLimit) {
          return@withContext ApkDownloadResult.Failed("APK exceeds safe size limit")
        }

        if (downloaded == 0L || (declaredLength > 0L && downloaded != declaredLength)) {
          return@withContext ApkDownloadResult.Failed("Incomplete APK download")
        }

        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        val shaText = fetchSmallText(shaUrl, maxBytes = 64 * 1024, acceptHeader = "text/plain").getOrNull()
        val expected = shaText?.let { GitHubUpdateCodec.extractSha256Token(it, release.apkAssetName ?: "apk") }
        if (expected == null || !expected.equals(actualSha, ignoreCase = true)) {
          return@withContext ApkDownloadResult.Failed("APK SHA-256 verification failed")
        }

        val verifyError = verifyDownloadedApk(tmpFile)
        if (verifyError != null) {
          return@withContext ApkDownloadResult.Failed(verifyError)
        }

        updatesDir.mkdirs()
        updatesDir.listFiles()?.forEach { it.delete() }
        val outFile = File(updatesDir, "babofon-update.apk")
        if (!tmpFile.renameTo(outFile)) {
          tmpFile.copyTo(outFile, overwrite = true)
          tmpFile.delete()
          val reverifyError = verifyDownloadedApk(outFile)
          if (reverifyError != null) {
            outFile.delete()
            return@withContext ApkDownloadResult.Failed(reverifyError)
          }
        }

        val providerUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        ApkDownloadResult.Ready(apkUri = providerUri)
      } catch (ce: CancellationException) {
        throw ce
      } catch (err: Exception) {
        ApkDownloadResult.Failed(err.message ?: "APK download failed")
      } finally {
        conn?.disconnect()
        if (tmpFile.exists()) {
          tmpFile.delete()
        }
      }
    }
  }

  private fun openValidatedConnection(
    urlString: String,
    connectTimeoutMs: Int,
    readTimeoutMs: Int,
    acceptHeader: String,
  ): HttpURLConnection {
    var currentUrl = urlString
    for (hop in 0..MAX_REDIRECT_HOPS) {
      require(GitHubUpdateCodec.isAllowedGitHubUrl(currentUrl)) { "Untrusted host URL" }
      val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
        connectTimeout = connectTimeoutMs
        readTimeout = readTimeoutMs
        useCaches = false
        instanceFollowRedirects = false
        setRequestProperty("Accept", acceptHeader)
        setRequestProperty("Cache-Control", "no-cache")
        setRequestProperty("User-Agent", "Babofon-Android/${installedVersionName()}")
      }
      val code = try {
        conn.responseCode
      } catch (err: Exception) {
        conn.disconnect()
        throw err
      }
      if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
        val location = conn.getHeaderField("Location")
        conn.disconnect()
        if (location.isNullOrBlank()) error("Redirect missing Location header")
        if (hop == MAX_REDIRECT_HOPS) error("Too many redirects")
        currentUrl = URL(URL(currentUrl), location).toString()
        continue
      }
      return conn
    }
    error("Too many redirects")
  }

  private fun fetchSmallText(
    urlString: String,
    maxBytes: Int,
    acceptHeader: String,
  ): Result<String> = runCatching {
    val conn = openValidatedConnection(
      urlString = urlString,
      connectTimeoutMs = 10_000,
      readTimeoutMs = 15_000,
      acceptHeader = acceptHeader,
    )
    try {
      val code = conn.responseCode
      if (code !in 200..299) {
        error("HTTP $code")
      }
      val bytes = conn.inputStream.use { it.readNBytesCompat(maxBytes) }
      String(bytes, Charsets.UTF_8)
    } finally {
      conn.disconnect()
    }
  }

  private fun InputStream.readNBytesCompat(maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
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
