package com.babofon.app.feature.messages

import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.blocklist.BlockedNumbersSnapshot
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.sms.SmsRepository
import com.babofon.app.data.sms.SmsThreadItemUi
import com.babofon.app.feature.messages.notification.SmsNotificationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class MessagesUiState(
  val showArchived: Boolean = false,
  val isDefaultSms: Boolean = false,
  val threads: List<SmsThreadItemUi> = emptyList(),
)

@HiltViewModel
class MessagesViewModel @Inject constructor(
  private val smsRepository: SmsRepository,
  private val permissionsManager: PermissionsManager,
  private val blocklistRepository: BlocklistRepository,
  private val notificationManager: SmsNotificationManager,
) : ViewModel() {

  private val _searchQuery = MutableStateFlow("")
  private val _showArchived = MutableStateFlow(false)
  private val _isDefaultSms = MutableStateFlow(false)
  val blockedKeys: StateFlow<BlockedNumbersSnapshot> = blocklistRepository.blockedSnapshotFlow

  /** Synchronous search text so rapid typing never drops characters behind combine. */
  var searchQuery by mutableStateOf("")
    private set

  init {
    blocklistRepository.ensureKeysObserverStarted()
    refreshDefaultSmsRole()
  }

  @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
  private val threadsFlow = combine(
    _searchQuery.debounce(150L),
    _showArchived,
  ) { query, archived -> query to archived }
    .flatMapLatest { (query, archived) ->
      smsRepository.observeThreads(query = query, showArchived = archived)
    }

  val uiState: StateFlow<MessagesUiState> = combine(
    _showArchived,
    _isDefaultSms,
    threadsFlow,
  ) { archived, defaultSms, threads ->
    MessagesUiState(
      showArchived = archived,
      isDefaultSms = defaultSms,
      threads = threads,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000),
    initialValue = MessagesUiState(),
  )

  fun refreshDefaultSmsRole() {
    viewModelScope.launch {
      _isDefaultSms.value = permissionsManager.snapshotAsync().isDefaultSms
    }
  }

  fun requestDefaultSmsIntent(): Intent? =
    permissionsManager.createRoleIntent(PermissionsManager.ROLE_SMS)

  fun onSearchQueryChange(query: String) {
    searchQuery = query
    _searchQuery.value = query
  }

  fun onShowArchivedChange(showArchived: Boolean) {
    _showArchived.value = showArchived
  }

  fun togglePin(thread: SmsThreadItemUi) {
    viewModelScope.launch {
      smsRepository.setPinned(thread.threadId, !thread.isPinned)
    }
  }

  fun toggleArchive(thread: SmsThreadItemUi) {
    viewModelScope.launch {
      smsRepository.setArchived(thread.threadId, !thread.isArchived)
    }
  }

  fun markRead(threadId: Long) {
    viewModelScope.launch {
      smsRepository.markThreadRead(threadId)
      notificationManager.cancelForThread(threadId)
    }
  }

  fun deleteThread(threadId: Long) {
    viewModelScope.launch {
      smsRepository.deleteThread(threadId)
      notificationManager.cancelForThread(threadId)
    }
  }

  fun pinThreads(threadIds: Set<Long>, pinned: Boolean) {
    if (threadIds.isEmpty()) return
    viewModelScope.launch {
      smsRepository.setThreadsPinned(threadIds, pinned)
    }
  }

  fun archiveThreads(threadIds: Set<Long>, archived: Boolean) {
    if (threadIds.isEmpty()) return
    viewModelScope.launch {
      threadIds.forEach { smsRepository.setArchived(it, archived) }
    }
  }

  fun markThreadsRead(threadIds: Set<Long>) {
    if (threadIds.isEmpty()) return
    viewModelScope.launch {
      smsRepository.markThreadsRead(threadIds)
      threadIds.forEach { notificationManager.cancelForThread(it) }
    }
  }

  fun deleteThreads(threadIds: Set<Long>) {
    if (threadIds.isEmpty()) return
    viewModelScope.launch {
      smsRepository.deleteThreads(threadIds)
      threadIds.forEach { notificationManager.cancelForThread(it) }
    }
  }

  fun isThreadBlocked(snapshot: BlockedNumbersSnapshot, thread: SmsThreadItemUi): Boolean =
    blocklistRepository.isPrecomputedBlocked(snapshot, thread.comparisonKey, thread.e164Address)

  fun blockAddresses(addresses: List<String>, onResult: (BlockActionResult) -> Unit) {
    viewModelScope.launch {
      onResult(blocklistRepository.blockNumbers(addresses))
    }
  }

  fun unblockAddress(address: String, onDone: (Boolean) -> Unit) {
    viewModelScope.launch {
      val ok = blocklistRepository.unblockNumber(address)
      onDone(ok)
    }
  }
}
