package com.babofon.app.feature.contacts

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.feature.contacts.model.ContactDetail
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class ContactDetailUiState(
  val isLoading: Boolean = true,
  val detail: ContactDetail? = null,
)

@HiltViewModel
class ContactDetailViewModel @Inject constructor(
  savedStateHandle: SavedStateHandle,
  private val contactsRepository: ContactsRepository,
  private val blocklistRepository: BlocklistRepository,
  appPreferences: AppPreferences,
) : ViewModel() {

  private val contactId: Long = checkNotNull(savedStateHandle["contactId"])

  private val _uiState = MutableStateFlow(ContactDetailUiState())
  val uiState: StateFlow<ContactDetailUiState> = _uiState.asStateFlow()
  val enlargedContactPhoto: StateFlow<Boolean?> = appPreferences.settingsFlow
    .map<_, Boolean?> { it.enlargedContactPhoto }
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = null,
    )
  val isBlocked: StateFlow<Boolean> = combine(
    _uiState,
    blocklistRepository.blockedSnapshotFlow,
  ) { state, snapshot ->
    state.detail?.phones?.any { blocklistRepository.isKeyBlocked(snapshot, it.number) } == true
  }.flowOn(Dispatchers.Default)
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = false,
    )
  private var loadJob: Job? = null

  init {
    blocklistRepository.ensureKeysObserverStarted()
    load()
  }

  fun load() {
    loadJob?.cancel()
    loadJob = viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true) }
      val loaded = contactsRepository.getContactDetails(contactId)
      _uiState.value = ContactDetailUiState(isLoading = false, detail = loaded)
    }
  }

  fun toggleFavorite() {
    val current = _uiState.value.detail ?: return
    val nextFavorite = !current.isFavorite
    _uiState.update { it.copy(detail = current.copy(isFavorite = nextFavorite)) }
    viewModelScope.launch {
      val updated = contactsRepository.toggleFavorite(current.contactId, nextFavorite)
      if (!updated) {
        _uiState.update { state ->
          val detail = state.detail
          if (detail != null && detail.contactId == current.contactId) {
            state.copy(detail = detail.copy(isFavorite = current.isFavorite))
          } else {
            state
          }
        }
      }
    }
  }

  fun deleteContact(onResult: (Boolean) -> Unit) {
    val current = _uiState.value.detail ?: run {
      onResult(false)
      return
    }
    viewModelScope.launch {
      val ok = contactsRepository.deleteContact(current.contactId, current.lookupKey)
      onResult(ok)
    }
  }

  fun toggleBlockContact(onResult: (Boolean, BlockActionResult?) -> Unit) {
    val numbers = _uiState.value.detail?.phones?.map { it.number }.orEmpty()
    if (numbers.isEmpty()) return
    viewModelScope.launch {
      val (blocked, result) = blocklistRepository.toggleBlockNumbers(numbers)
      onResult(blocked, result)
    }
  }
}
