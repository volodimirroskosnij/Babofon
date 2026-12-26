package com.babofon.app.feature.onboarding

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.di.IoDispatcher
import com.babofon.app.core.model.AppLanguage
import com.babofon.app.core.permissions.PermissionOverviewState
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.contacts.ContactAccountFilter
import com.babofon.app.data.contacts.ContactAccountOption
import com.babofon.app.data.contacts.ContactsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
  private val permissionsManager: PermissionsManager,
  private val blocklistRepository: BlocklistRepository,
  private val appLocaleManager: AppLocaleManager,
  private val appPreferences: AppPreferences,
  private val contactsRepository: ContactsRepository,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

  private val _state = MutableStateFlow(PermissionOverviewState())
  val state: StateFlow<PermissionOverviewState> = _state.asStateFlow()

  private val _currentLanguage = MutableStateFlow(AppLanguage.SYSTEM)
  val currentLanguage: StateFlow<AppLanguage> = _currentLanguage.asStateFlow()

  val contactAccountFilter: StateFlow<ContactAccountFilter> = appPreferences.settingsFlow
    .map { it.contactAccountFilter }
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = ContactAccountFilter.None,
    )

  private val _contactAccountOptions = MutableStateFlow<List<ContactAccountOption>>(emptyList())
  val contactAccountOptions: StateFlow<List<ContactAccountOption>> = _contactAccountOptions.asStateFlow()

  private val _isLoadingContactAccounts = MutableStateFlow(false)
  val isLoadingContactAccounts: StateFlow<Boolean> = _isLoadingContactAccounts.asStateFlow()

  private var refreshJob: Job? = null
  @Volatile
  private var languageUpdateInFlight = false

  val requiredPermissions: Array<String>
    get() = permissionsManager.requiredPermissions

  init {
    refresh()
  }

  fun refresh() {
    refreshJob?.cancel()
    refreshJob = viewModelScope.launch {
      val snap = permissionsManager.snapshotAsync()
      _state.value = snap
      if (snap.isDefaultDialer || snap.isDefaultSms) {
        blocklistRepository.ensureKeysObserverStarted()
      }
      if (!languageUpdateInFlight) {
        val lang = withContext(ioDispatcher) { appLocaleManager.readCurrentLanguage() }
        if (!languageUpdateInFlight) {
          _currentLanguage.value = lang
        }
      }
      if (snap.contactsGranted) {
        _isLoadingContactAccounts.value = true
        try {
          _contactAccountOptions.value = contactsRepository.getContactAccountOptions()
        } finally {
          _isLoadingContactAccounts.value = false
        }
      }
    }
  }

  fun setLanguage(language: AppLanguage, onNeedRecreate: () -> Unit = {}) {
    _currentLanguage.value = language
    languageUpdateInFlight = true
    viewModelScope.launch {
      try {
        val needsRecreate = withContext(ioDispatcher) {
          appLocaleManager.setLanguage(language)
        }
        if (needsRecreate) {
          onNeedRecreate()
        }
      } finally {
        languageUpdateInFlight = false
      }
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
        appPreferences.setContactAccountFilter(filter)
        contactsRepository.syncFromSystem()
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
