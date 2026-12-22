package com.babofon.app.feature.onboarding

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.permissions.PermissionOverviewState
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.blocklist.BlocklistRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
  private val permissionsManager: PermissionsManager,
  private val blocklistRepository: BlocklistRepository,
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
      val snap = permissionsManager.snapshotAsync()
      _state.value = snap
      if (snap.isDefaultDialer || snap.isDefaultSms) {
        blocklistRepository.ensureKeysObserverStarted()
      }
    }
  }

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

  fun appSettingsIntent() = permissionsManager.createAppSettingsIntent()
}
