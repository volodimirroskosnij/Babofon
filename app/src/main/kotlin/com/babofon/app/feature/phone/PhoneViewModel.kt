package com.babofon.app.feature.phone

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.babofon.app.core.model.ContactRowUi
import com.babofon.app.core.model.FavoriteContactUi
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.core.telecom.SimManager
import com.babofon.app.core.telecom.SimSlotInfo
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.blocklist.BlockedNumbersSnapshot
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.calllog.CallLogFilter
import com.babofon.app.data.calllog.CallLogItemUi
import com.babofon.app.data.calllog.CallLogRepository
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.feature.incall.CallNotificationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class PhoneUiState(
  val filter: CallLogFilter = CallLogFilter.ALL,
  val dialpadInput: String = "",
  val dialpadFormatted: String = "",
  val activeSims: List<SimSlotInfo> = emptyList(),
  val favorites: List<FavoriteContactUi> = emptyList(),
  val dialpadMatches: List<ContactRowUi> = emptyList(),
)

@HiltViewModel
class PhoneViewModel @Inject constructor(
  private val normalizer: PhoneNumberNormalizer,
  private val contactsRepository: ContactsRepository,
  private val callLogRepository: CallLogRepository,
  private val simManager: SimManager,
  private val blocklistRepository: BlocklistRepository,
  private val callNotificationManager: CallNotificationManager,
) : ViewModel() {

  private val _searchQuery = MutableStateFlow("")
  private val _filter = MutableStateFlow(CallLogFilter.ALL)
  private val _dialpadInput = MutableStateFlow("")
  private val _activeSims = MutableStateFlow<List<SimSlotInfo>>(emptyList())

  /** Synchronous search text so rapid typing never races with background UI combines. */
  var searchQuery by mutableStateOf("")
    private set

  @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
  val pagedCalls: Flow<PagingData<CallLogItemUi>> = combine(
    _filter,
    _searchQuery.debounce(150L),
  ) { filter, query -> filter to query }
    .flatMapLatest { (filter, query) ->
      callLogRepository.observePagedCalls(filter = filter, query = query)
    }
    .cachedIn(viewModelScope)

  @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
  private val dialpadMatchesFlow: StateFlow<List<ContactRowUi>> = _dialpadInput
    .debounce(80L)
    .mapLatest { digits ->
      if (digits.isBlank()) emptyList() else contactsRepository.searchDialpadContacts(digits)
    }
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = emptyList(),
    )

  val uiState: StateFlow<PhoneUiState> = combine(
    combine(_filter, _dialpadInput) { filter, input -> filter to input },
    combine(_activeSims, contactsRepository.observeFavorites(), dialpadMatchesFlow) { sims, favs, matches ->
      Triple(sims, favs, matches)
    },
  ) { (filter, input), (sims, favs, matches) ->
    PhoneUiState(
      filter = filter,
      dialpadInput = input,
      dialpadFormatted = if (input.isEmpty()) "" else normalizer.formatForDisplay(input),
      activeSims = sims,
      favorites = favs.filter { it.phoneNumber.isNotBlank() },
      dialpadMatches = matches,
    )
  }.flowOn(Dispatchers.Default)
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = PhoneUiState(),
    )

  val blockedKeys: StateFlow<BlockedNumbersSnapshot> = blocklistRepository.blockedSnapshotFlow

  init {
    blocklistRepository.ensureKeysObserverStarted()
    refreshSims()
  }

  fun refreshSims() {
    viewModelScope.launch {
      _activeSims.value = simManager.refreshActiveSims()
    }
  }

  fun markMissedCallsAsRead() {
    viewModelScope.launch {
      callLogRepository.markMissedCallsAsRead()
      callNotificationManager.cancelMissedCallNotification()
      callNotificationManager.cancelSystemMissedCallsNotification()
    }
  }

  fun deleteCallEntry(callId: Long) {
    viewModelScope.launch {
      callLogRepository.deleteCallEntry(callId)
    }
  }

  fun deleteCallEntries(callIds: Set<Long>) {
    if (callIds.isEmpty()) return
    viewModelScope.launch {
      callLogRepository.deleteCallEntries(callIds)
    }
  }

  fun isEntryBlocked(snapshot: BlockedNumbersSnapshot, entry: CallLogItemUi): Boolean =
    entry.isDialable && blocklistRepository.isPrecomputedBlocked(snapshot, entry.comparisonKey, entry.e164Number)

  fun blockNumbers(numbers: List<String>, onResult: (BlockActionResult) -> Unit) {
    viewModelScope.launch {
      onResult(blocklistRepository.blockNumbers(numbers))
    }
  }

  fun unblockNumber(number: String, onDone: (Boolean) -> Unit) {
    viewModelScope.launch {
      val ok = blocklistRepository.unblockNumber(number)
      onDone(ok)
    }
  }

  fun onSearchQueryChange(query: String) {
    searchQuery = query
    _searchQuery.value = query
  }

  fun onFilterSelected(filter: CallLogFilter) {
    _filter.value = filter
  }

  fun onDialpadDigit(digit: String) {
    _dialpadInput.update { it + digit }
  }

  fun setDialpadNumber(number: String) {
    _dialpadInput.value = number
  }

  fun onDialpadBackspace() {
    _dialpadInput.update { if (it.isEmpty()) "" else it.dropLast(1) }
  }

  fun onDialpadClear() {
    _dialpadInput.value = ""
  }
}
