package com.babofon.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.datastore.UserSettings
import com.babofon.app.core.model.ThemeMode
import com.babofon.app.data.updates.GitHubUpdateRepository
import com.babofon.app.ui.theme.RemoteThemePack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CustomizationViewModel @Inject constructor(
  private val preferences: AppPreferences,
  gitHubUpdateRepository: GitHubUpdateRepository,
  private val localeManager: AppLocaleManager,
) : ViewModel() {

  val userSettings: StateFlow<UserSettings> = preferences.settingsFlow.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000),
    initialValue = UserSettings(),
  )

  val remotePacks: StateFlow<List<RemoteThemePack>> = gitHubUpdateRepository.remoteThemePacks

  private val _isUkrainian = MutableStateFlow(false)
  val isUkrainian: StateFlow<Boolean> = _isUkrainian.asStateFlow()

  init {
    refreshLocale()
  }

  fun refreshLocale() {
    viewModelScope.launch(Dispatchers.IO) {
      _isUkrainian.value = localeManager.isUkrainianActive()
    }
  }

  fun selectThemePack(packId: String) {
    viewModelScope.launch {
      preferences.setThemePackId(packId)
    }
  }

  fun setThemeMode(mode: ThemeMode) {
    viewModelScope.launch { preferences.setThemeMode(mode) }
  }

  fun setFestiveBackground(enabled: Boolean) {
    viewModelScope.launch { preferences.setFestiveBackgroundEnabled(enabled) }
  }

  fun setSnowfall(enabled: Boolean) {
    viewModelScope.launch { preferences.setSnowfallEnabled(enabled) }
  }

  fun setGarland(enabled: Boolean) {
    viewModelScope.launch { preferences.setGarlandEnabled(enabled) }
  }
}
