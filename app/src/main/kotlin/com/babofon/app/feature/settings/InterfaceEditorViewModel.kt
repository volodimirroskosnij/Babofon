package com.babofon.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.datastore.UserSettings
import com.babofon.app.data.editor.ScreenLayoutRepository
import com.babofon.app.data.updates.GitHubUpdateRepository
import com.babofon.app.ui.editor.IncomingCallLayoutConfig
import com.babofon.app.ui.theme.RemoteThemePack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class InterfaceEditorViewModel @Inject constructor(
  appPreferences: AppPreferences,
  private val screenLayoutRepository: ScreenLayoutRepository,
  gitHubUpdateRepository: GitHubUpdateRepository,
) : ViewModel() {

  val userSettings: StateFlow<UserSettings> = appPreferences.settingsFlow.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000),
    initialValue = UserSettings(),
  )

  val incomingCallLayout: StateFlow<IncomingCallLayoutConfig> =
    screenLayoutRepository.incomingCallLayout.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = screenLayoutRepository.incomingCallLayoutState.value ?: IncomingCallLayoutConfig.Default,
    )

  val remotePacks: StateFlow<List<RemoteThemePack>> = gitHubUpdateRepository.remoteThemePacks

  private val _isSaving = MutableStateFlow(false)
  val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

  fun saveIncomingCallLayout(layout: IncomingCallLayoutConfig, onSaved: () -> Unit = {}) {
    if (_isSaving.value) return
    _isSaving.value = true
    viewModelScope.launch {
      try {
        screenLayoutRepository.saveIncomingCallLayout(layout)
        onSaved()
      } finally {
        _isSaving.value = false
      }
    }
  }
}
