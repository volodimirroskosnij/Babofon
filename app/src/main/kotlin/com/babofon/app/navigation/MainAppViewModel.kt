package com.babofon.app.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.telecom.CallPlacementResult
import com.babofon.app.core.telecom.CallPlacer
import com.babofon.app.core.telecom.SimSlotInfo
import com.babofon.app.data.updates.GitHubUpdateRepository
import com.babofon.app.feature.incall.CallController
import com.babofon.app.feature.incall.InCallUiState
import com.babofon.app.ui.theme.BuiltinThemeIds
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppWhatsNewUi(
  val versionName: String,
  val summary: String,
)

@HiltViewModel
class MainAppViewModel @Inject constructor(
  private val callPlacer: CallPlacer,
  private val callController: CallController,
  private val appPreferences: AppPreferences,
  private val gitHubUpdateRepository: GitHubUpdateRepository,
) : ViewModel() {

  val callUiState: StateFlow<InCallUiState> = callController.uiState

  private val _whatsNew = MutableStateFlow<AppWhatsNewUi?>(null)
  val whatsNew: StateFlow<AppWhatsNewUi?> = _whatsNew.asStateFlow()

  val smsComposeWarningEnabled: StateFlow<Boolean> = appPreferences.settingsFlow
    .map { it.smsComposeWarningEnabled }
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = true,
    )

  private val _pendingSimSelection = MutableStateFlow<CallPlacementResult.NeedsSimSelection?>(null)
  val pendingSimSelection: StateFlow<CallPlacementResult.NeedsSimSelection?> = _pendingSimSelection.asStateFlow()

  private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()

  fun placeCall(number: String, simSlotOverride: Int? = null) {
    viewModelScope.launch {
      when (val result = callPlacer.tryPlaceCall(number, simSlotOverride)) {
        CallPlacementResult.Placed -> Unit
        is CallPlacementResult.NeedsSimSelection -> _pendingSimSelection.value = result
        is CallPlacementResult.Failed -> _uiMessages.tryEmit(result.reason)
      }
    }
  }

  fun confirmSimSelection(sim: SimSlotInfo) {
    val pending = _pendingSimSelection.value ?: return
    _pendingSimSelection.value = null
    viewModelScope.launch {
      val result = callPlacer.placeWithHandle(pending.number, sim.phoneAccountHandle)
      if (result is CallPlacementResult.Failed) {
        _uiMessages.tryEmit(result.reason)
      }
    }
  }

  fun dismissSimSelection() {
    _pendingSimSelection.value = null
  }

  fun returnToActiveCall() {
    callController.openInCallScreen()
  }

  private var pendingSeenVersion: String? = null
  private var autoSyncedMissingTheme = false

  init {
    viewModelScope.launch {
      gitHubUpdateRepository.remoteThemeCacheLoaded.first { it }
      if (autoSyncedMissingTheme) return@launch
      val settings = appPreferences.settingsFlow.first()
      val packs = gitHubUpdateRepository.remoteThemePacks.value
      if (settings.themePackId != BuiltinThemeIds.DEFAULT && packs.none { it.id == settings.themePackId }) {
        autoSyncedMissingTheme = true
        gitHubUpdateRepository.fetchAndCacheThemePacks()
      }
    }
  }

  fun checkAppUpdateChangelog(fallbackSummary: String) {
    viewModelScope.launch {
      val currentVersion = gitHubUpdateRepository.installedVersionName()
      val tracking = appPreferences.readVersionTracking()
      if (tracking.lastSeenVersion == currentVersion) return@launch

      val upgraded = tracking.lastSeenVersion.isNotEmpty() ||
        tracking.hasPriorSettings ||
        gitHubUpdateRepository.isUpdatedOverExistingInstall()
      if (!upgraded) {
        appPreferences.markAppVersionSeen(currentVersion)
        return@launch
      }

      val summary = if (
        tracking.pendingUpdateVersion == currentVersion &&
        tracking.pendingUpdateNotes.isNotBlank()
      ) {
        tracking.pendingUpdateNotes
      } else {
        fallbackSummary
      }
      pendingSeenVersion = currentVersion
      _whatsNew.value = AppWhatsNewUi(versionName = currentVersion, summary = summary)
    }
  }

  fun dismissWhatsNew() {
    _whatsNew.value = null
    val ver = pendingSeenVersion ?: gitHubUpdateRepository.installedVersionName()
    pendingSeenVersion = null
    viewModelScope.launch {
      appPreferences.markAppVersionSeen(ver)
    }
  }
}
