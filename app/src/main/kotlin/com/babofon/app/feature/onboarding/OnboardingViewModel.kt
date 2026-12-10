package com.babofon.app.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.permissions.PermissionOverviewState
import com.babofon.app.core.permissions.PermissionsManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
  private val permissionsManager: PermissionsManager,
) : ViewModel() {

  private val _state = MutableStateFlow(PermissionOverviewState())
  val state: StateFlow<PermissionOverviewState> = _state.asStateFlow()

  val requiredPermissions: Array<String>
    get() = permissionsManager.requiredPermissions

  init {
    refresh()
  }

  fun refresh() {
    viewModelScope.launch {
      _state.value = permissionsManager.snapshotAsync()
    }
  }

  fun dialerRoleIntent() = permissionsManager.createRoleOrSwitchIntent(PermissionsManager.ROLE_DIALER)

  fun smsRoleIntent() = permissionsManager.createRoleOrSwitchIntent(PermissionsManager.ROLE_SMS)

  fun appSettingsIntent() = permissionsManager.createAppSettingsIntent()
}
