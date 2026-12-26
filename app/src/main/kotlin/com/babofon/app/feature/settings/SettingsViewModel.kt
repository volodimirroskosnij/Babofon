package com.babofon.app.feature.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.common.DiagnosticsReportBuilder
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.datastore.UserSettings
import com.babofon.app.core.di.IoDispatcher
import com.babofon.app.core.model.AppLanguage
import com.babofon.app.core.model.DefaultSimPreference
import com.babofon.app.core.permissions.PermissionOverviewState
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.contacts.ContactAccountFilter
import com.babofon.app.data.contacts.ContactAccountOption
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.data.editor.ScreenLayoutRepository
import com.babofon.app.data.updates.ApkDownloadResult
import com.babofon.app.data.updates.DEFAULT_GITHUB_REPO
import com.babofon.app.data.updates.DEFAULT_GITHUB_URL
import com.babofon.app.data.updates.GitHubReleaseInfo
import com.babofon.app.data.updates.GitHubUpdateCodec
import com.babofon.app.data.updates.GitHubUpdateRepository
import com.babofon.app.data.updates.ReleaseCheckResult
import com.babofon.app.data.updates.ResourceSyncResult
import com.babofon.app.ui.theme.RemoteThemePack
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@Immutable
data class SettingsUpdateUiState(
  val installedVersion: String = "0.5.3",
  val isCheckingRelease: Boolean = false,
  val isSyncingResources: Boolean = false,
  val isDownloadingApk: Boolean = false,
  val downloadProgress: Float = 0f,
  val availableRelease: GitHubReleaseInfo? = null,
  val readyApkUri: Uri? = null,
  val customizationUpdateSummary: String? = null,
  val statusCode: String? = null,
  val statusArg: String? = null,
  val isError: Boolean = false,
  val isUkrainian: Boolean = false,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
  @ApplicationContext private val context: Context,
  private val appLocaleManager: AppLocaleManager,
  private val preferences: AppPreferences,
  private val screenLayoutRepository: ScreenLayoutRepository,
  private val permissionsManager: PermissionsManager,
  private val gitHubUpdateRepository: GitHubUpdateRepository,
  private val blocklistRepository: BlocklistRepository,
  private val contactsRepository: ContactsRepository,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

  val userSettings: StateFlow<UserSettings> = preferences.settingsFlow.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000),
    initialValue = UserSettings(),
  )

  val remotePacks: StateFlow<List<RemoteThemePack>> = gitHubUpdateRepository.remoteThemePacks

  private val _permissions = MutableStateFlow(PermissionOverviewState())
  val permissions: StateFlow<PermissionOverviewState> = _permissions.asStateFlow()

  private val _currentLanguage = MutableStateFlow(AppLanguage.SYSTEM)
  val currentLanguage: StateFlow<AppLanguage> = _currentLanguage.asStateFlow()

  private val _hasCameraPermission = MutableStateFlow(false)
  val hasCameraPermission: StateFlow<Boolean> = _hasCameraPermission.asStateFlow()

  private val _powerButtonEndsCallEnabled = MutableStateFlow(false)
  val powerButtonEndsCallEnabled: StateFlow<Boolean> = _powerButtonEndsCallEnabled.asStateFlow()

  private val _contactAccountOptions = MutableStateFlow<List<ContactAccountOption>>(emptyList())
  val contactAccountOptions: StateFlow<List<ContactAccountOption>> = _contactAccountOptions.asStateFlow()

  private val _isLoadingContactAccounts = MutableStateFlow(false)
  val isLoadingContactAccounts: StateFlow<Boolean> = _isLoadingContactAccounts.asStateFlow()

  private val _apkReadyToInstallEvents = MutableSharedFlow<Uri>(extraBufferCapacity = 1)
  val apkReadyToInstallEvents: SharedFlow<Uri> = _apkReadyToInstallEvents.asSharedFlow()

  private val _updateState = MutableStateFlow(
    SettingsUpdateUiState(installedVersion = gitHubUpdateRepository.installedVersionName()),
  )
  val updateState: StateFlow<SettingsUpdateUiState> = _updateState.asStateFlow()

  init {
    refreshSystemStatus()
  }

  fun refreshSystemStatus() {
    viewModelScope.launch {
      val permSnapshot = permissionsManager.snapshotAsync()
      _permissions.value = permSnapshot
      if (permSnapshot.isDefaultDialer || permSnapshot.isDefaultSms) {
        blocklistRepository.ensureKeysObserverStarted()
      }
      val (lang, isUk) = withContext(ioDispatcher) {
        appLocaleManager.readCurrentLanguage() to appLocaleManager.isUkrainianActive()
      }
      val (hasCam, powerEndsCall) = withContext(ioDispatcher) {
        val cam = ContextCompat.checkSelfPermission(
          context,
          Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        val powerEnds = runCatching {
          Settings.Secure.getInt(context.contentResolver, "incall_power_button_behavior", 1) == 2
        }.getOrDefault(false)
        cam to powerEnds
      }
      val cachedReadyApk = if (_updateState.value.readyApkUri == null && !_updateState.value.isDownloadingApk) {
        gitHubUpdateRepository.findVerifiedCachedApkUri()
      } else {
        _updateState.value.readyApkUri
      }
      val accountOptions = contactsRepository.getContactAccountOptions()
      _currentLanguage.value = lang
      _hasCameraPermission.value = hasCam
      _powerButtonEndsCallEnabled.value = powerEndsCall
      _contactAccountOptions.value = accountOptions
      _updateState.update { it.copy(isUkrainian = isUk, readyApkUri = cachedReadyApk) }
    }
  }

  fun refreshContactAccounts() {
    viewModelScope.launch {
      _isLoadingContactAccounts.value = true
      try {
        _contactAccountOptions.value = contactsRepository.getContactAccountOptions()
      } finally {
        _isLoadingContactAccounts.value = false
      }
    }
  }

  fun setContactAccountFilter(filter: ContactAccountFilter) {
    viewModelScope.launch {
      withContext(NonCancellable) {
        preferences.setContactAccountFilter(filter)
        contactsRepository.syncFromSystem()
      }
    }
  }

  fun setDefaultSim(sim: DefaultSimPreference) {
    viewModelScope.launch { preferences.setDefaultSim(sim) }
  }

  fun setEnlargedContactPhoto(enabled: Boolean) {
    viewModelScope.launch { preferences.setEnlargedContactPhoto(enabled) }
  }

  fun setSmsComposeWarningEnabled(enabled: Boolean) {
    viewModelScope.launch { preferences.setSmsComposeWarningEnabled(enabled) }
  }

  fun setSilentUnknownCallersEnabled(enabled: Boolean) {
    viewModelScope.launch { preferences.setSilentUnknownCallersEnabled(enabled) }
  }

  fun setCameraFlashBlockEnabled(enabled: Boolean) {
    viewModelScope.launch { preferences.setCameraFlashBlockEnabled(enabled) }
  }

  fun onCameraPermissionResult(granted: Boolean) {
    _hasCameraPermission.value = granted
    viewModelScope.launch {
      preferences.setCameraFlashBlockEnabled(granted)
    }
  }

  fun accessibilitySettingsIntent(): Intent =
    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

  fun buildDiagnosticsReport(onReady: (String) -> Unit) {
    viewModelScope.launch {
      val report = withContext(ioDispatcher) {
        val perms = permissionsManager.snapshotAsync()
        val settings = preferences.settingsFlow.first()
        val incomingLayout = screenLayoutRepository.getIncomingCallLayout()
        val snapshot = DiagnosticsReportBuilder.collectSnapshot(
          context = context,
          appVersionName = gitHubUpdateRepository.installedVersionName(),
          appVersionCode = gitHubUpdateRepository.installedVersionCode(),
          permissions = perms,
          settings = settings,
          incomingLayout = incomingLayout,
        )
        DiagnosticsReportBuilder.formatReport(snapshot)
      }
      onReady(report)
    }
  }

  fun setLanguage(language: AppLanguage, onNeedRecreate: () -> Unit = {}) {
    _currentLanguage.value = language
    viewModelScope.launch {
      val needsRecreate = withContext(ioDispatcher) {
        appLocaleManager.setLanguage(language)
      }
      if (needsRecreate) {
        onNeedRecreate()
      }
    }
  }

  val repositoryUrl: String = DEFAULT_GITHUB_URL

  fun checkGitHubUpdates() {
    if (_updateState.value.isCheckingRelease || _updateState.value.isDownloadingApk) return
    _updateState.update {
      it.copy(
        isCheckingRelease = true,
        statusCode = null,
        statusArg = null,
        isError = false,
        availableRelease = null,
        readyApkUri = null,
      )
    }
    viewModelScope.launch {
      when (val res = gitHubUpdateRepository.checkLatestAppRelease(DEFAULT_GITHUB_REPO)) {
        is ReleaseCheckResult.UpdateAvailable -> _updateState.update {
          it.copy(
            isCheckingRelease = false,
            availableRelease = res.release,
            statusCode = "UPDATE_AVAILABLE",
            statusArg = res.release.versionName,
            isError = false,
          )
        }
        is ReleaseCheckResult.UpToDate -> _updateState.update {
          it.copy(
            isCheckingRelease = false,
            statusCode = "IN_PROGRESS",
            statusArg = null,
            isError = false,
          )
        }
        is ReleaseCheckResult.Failed -> {
          DiagnosticsReportBuilder.recordNonFatalEvent(
            "UpdateCheck",
            DiagnosticsReportBuilder.sanitizeErrorCode(res.reason),
          )
          _updateState.update {
            it.copy(
              isCheckingRelease = false,
              statusCode = "ERROR",
              statusArg = res.reason,
              isError = true,
            )
          }
        }
      }
    }
  }

  fun syncResourcesFromGitHub() {
    if (_updateState.value.isSyncingResources) return
    _updateState.update {
      it.copy(
        isSyncingResources = true,
        statusCode = null,
        statusArg = null,
        isError = false,
        customizationUpdateSummary = null,
      )
    }
    viewModelScope.launch {
      val isUk = withContext(ioDispatcher) { appLocaleManager.isUkrainianActive() }
      when (val res = gitHubUpdateRepository.fetchAndCacheThemePacks(DEFAULT_GITHUB_REPO)) {
        is ResourceSyncResult.Updated -> {
          val summary = if (isUk) res.summaryUk else res.summaryEn
          _updateState.update {
            it.copy(
              isSyncingResources = false,
              statusCode = null,
              statusArg = null,
              isError = false,
              isUkrainian = isUk,
              customizationUpdateSummary = summary.ifBlank { null },
            )
          }
        }
        ResourceSyncResult.NoChanges -> _updateState.update {
          it.copy(
            isSyncingResources = false,
            statusCode = "IN_PROGRESS",
            statusArg = null,
            isError = false,
            customizationUpdateSummary = null,
          )
        }
        is ResourceSyncResult.Failed -> _updateState.update {
          it.copy(
            isSyncingResources = false,
            statusCode = "ERROR",
            statusArg = res.reason,
            isError = true,
          )
        }
      }
    }
  }

  fun downloadAvailableApk() {
    val release = _updateState.value.availableRelease ?: return
    if (_updateState.value.isDownloadingApk) return
    _updateState.update {
      it.copy(isDownloadingApk = true, downloadProgress = 0f, statusCode = null, statusArg = null, isError = false)
    }
    viewModelScope.launch {
      when (
        val res = gitHubUpdateRepository.downloadAndVerifyApk(release) { progress ->
          _updateState.update { it.copy(downloadProgress = progress) }
        }
      ) {
        is ApkDownloadResult.Ready -> {
          val shortNotes = GitHubUpdateCodec.summarizeChangelog(release.changelog)
          preferences.savePendingUpdateNotes(release.versionName, shortNotes)
          _updateState.update {
            it.copy(
              isDownloadingApk = false,
              downloadProgress = 1f,
              readyApkUri = res.apkUri,
              statusCode = null,
              isError = false,
            )
          }
          _apkReadyToInstallEvents.tryEmit(res.apkUri)
        }
        is ApkDownloadResult.Failed -> _updateState.update {
          it.copy(
            isDownloadingApk = false,
            statusCode = "ERROR",
            statusArg = res.reason,
            isError = true,
          )
        }
      }
    }
  }

  fun dismissReleaseDialog() {
    _updateState.update { it.copy(availableRelease = null, downloadProgress = 0f) }
  }

  fun dismissCustomizationUpdateDialog() {
    _updateState.update { it.copy(customizationUpdateSummary = null) }
  }

  fun canRequestPackageInstalls(): Boolean = gitHubUpdateRepository.canRequestPackageInstalls()

  fun unknownSourcesIntent(): Intent = gitHubUpdateRepository.createUnknownSourcesIntent()

  fun installApkIntent(apkUri: Uri): Intent = gitHubUpdateRepository.createInstallApkIntent(apkUri)

  fun prepareDialerRoleIntent(onReady: (Intent) -> Unit) {
    viewModelScope.launch {
      val intent = withContext(Dispatchers.Default) {
        permissionsManager.createRoleOrSwitchIntent(PermissionsManager.ROLE_DIALER)
      }
      onReady(intent)
    }
  }

  fun prepareSmsRoleIntent(onReady: (Intent) -> Unit) {
    viewModelScope.launch {
      val intent = withContext(Dispatchers.Default) {
        permissionsManager.createRoleOrSwitchIntent(PermissionsManager.ROLE_SMS)
      }
      onReady(intent)
    }
  }
}
