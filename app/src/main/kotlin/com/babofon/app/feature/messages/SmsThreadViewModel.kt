package com.babofon.app.feature.messages

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.model.DefaultSimPreference
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.core.telecom.SimManager
import com.babofon.app.core.telecom.SimSlotInfo
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.data.sms.SmsLengthInfo
import com.babofon.app.data.sms.SmsMessageUi
import com.babofon.app.data.sms.SmsRepository
import com.babofon.app.data.sms.SmsSendResult
import com.babofon.app.data.sms.SmsSender
import com.babofon.app.data.sms.SmsSenderClassifier
import com.babofon.app.feature.messages.notification.SmsNotificationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class SmsThreadUiState(
  val threadId: Long = -1L,
  val address: String = "",
  val displayName: String = "",
  val photoUri: String? = null,
  val contactId: Long? = null,
  val isReadOnly: Boolean = false,
  val isPinned: Boolean = false,
  val isArchived: Boolean = false,
  val isBlocked: Boolean = false,
  val activeSims: List<SimSlotInfo> = emptyList(),
  val selectedSimSlot: Int = 1,
)

object SmsThreadRouteMatcher {
  /**
   * Determines whether incoming route arguments point to the same SMS conversation already loaded,
   * including when opened by address (`routeThreadId <= 0`) after `_threadId` resolved to a positive ID.
   */
  fun isSameThread(
    routeThreadId: Long,
    routeAddress: String,
    currentThreadId: Long,
    currentAddress: String,
    comparisonKeyOf: (String) -> String,
    e164Of: (String) -> String,
    hasConflictingE164: (String, String) -> Boolean,
  ): Boolean {
    if (routeThreadId > 0L && currentThreadId == routeThreadId) return true
    if (routeThreadId <= 0L) {
      val targetAddr = routeAddress.trim()
      val curAddr = currentAddress.trim()
      if (targetAddr.isEmpty() && curAddr.isEmpty() && currentThreadId <= 0L) return true
      if (targetAddr.isNotEmpty() && curAddr.isNotEmpty()) {
        if (targetAddr.equals(curAddr, ignoreCase = true)) return true
        val targetKey = comparisonKeyOf(targetAddr)
        val curKey = comparisonKeyOf(curAddr)
        if (targetKey.isNotEmpty() && targetKey == curKey) {
          return !hasConflictingE164(e164Of(targetAddr), e164Of(curAddr))
        }
      }
    }
    return false
  }
}

@HiltViewModel
class SmsThreadViewModel @Inject constructor(
  savedStateHandle: SavedStateHandle,
  private val smsRepository: SmsRepository,
  private val smsSender: SmsSender,
  private val contactsRepository: ContactsRepository,
  private val simManager: SimManager,
  private val appPreferences: AppPreferences,
  private val normalizer: PhoneNumberNormalizer,
  private val notificationManager: SmsNotificationManager,
  private val blocklistRepository: BlocklistRepository,
) : ViewModel() {

  private val initialThreadId: Long = savedStateHandle.get<Long>("threadId") ?: -1L
  private val initialAddress: String = savedStateHandle.get<String>("address").orEmpty()
  private val initialBody: String = savedStateHandle.get<String>("body").orEmpty()
  val initialWarningConfirmed: Boolean = savedStateHandle.get<Boolean>("confirmed") ?: false

  val smsComposeWarningEnabled: StateFlow<Boolean> = appPreferences.settingsFlow
    .map { it.smsComposeWarningEnabled }
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = true,
    )

  private val _threadId = MutableStateFlow(initialThreadId)
  private val _address = MutableStateFlow(initialAddress)
  private val _draftText = MutableStateFlow(initialBody)
  private val _selectedSimSlot = MutableStateFlow(1)
  private val _activeSims = MutableStateFlow<List<SimSlotInfo>>(emptyList())
  private val retryingIds = HashSet<Long>()
  private var initJob: Job? = null
  private var lastPersistedDraft: String = ""
  private var isSendingMessage = false
  private var isDeleted = false
  @Volatile
  private var isThreadScreenActive = false

  /** Synchronous Compose snapshot state so rapid typing never races with async flows. */
  var draftText by mutableStateOf(initialBody)
    private set

  @OptIn(ExperimentalCoroutinesApi::class)
  val lengthInfo: StateFlow<SmsLengthInfo> = _draftText
    .mapLatest { text -> smsSender.calculateLength(text) }
    .flowOn(Dispatchers.Default)
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = smsSender.calculateLength(initialBody),
    )

  @OptIn(ExperimentalCoroutinesApi::class)
  val pagedMessages: Flow<PagingData<SmsMessageUi>> = _threadId
    .flatMapLatest { id ->
      if (id > 0L) smsRepository.observePagedMessages(id) else flowOf(PagingData.empty())
    }
    .cachedIn(viewModelScope)

  @OptIn(ExperimentalCoroutinesApi::class)
  private val metaFlow = _threadId.flatMapLatest { id ->
    if (id > 0L) smsRepository.observeThreadMeta(id) else flowOf(null)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  private val headerInfoFlow = combine(
    _address,
    contactsRepository.contactCacheRevision,
  ) { addr, _ -> addr }
    .mapLatest { addr ->
      if (addr.isBlank()) {
        Triple("", null, null)
      } else {
        val isReadOnly = SmsSenderClassifier.isReadOnlySender(addr)
        val contact = if (!isReadOnly) contactsRepository.findContactByPhoneWithFallback(addr) else null
        val display = contact?.displayName
          ?: if (isReadOnly) addr else normalizer.formatForDisplay(addr).ifBlank { addr }
        Triple(display, contact?.photoUri, contact?.contactId)
      }
    }
    .flowOn(Dispatchers.IO)

  private val blockedStateFlow = combine(
    _address,
    blocklistRepository.blockedSnapshotFlow,
  ) { addr, snapshot ->
    addr.isNotBlank() && blocklistRepository.isKeyBlocked(snapshot, addr)
  }.flowOn(Dispatchers.Default)

  val uiState: StateFlow<SmsThreadUiState> = combine(
    combine(_threadId, _address, _selectedSimSlot, _activeSims) { tid, addr, simSlot, sims ->
      Quad(tid, addr, simSlot, sims)
    },
    combine(headerInfoFlow, metaFlow, blockedStateFlow) { header, meta, isBlocked ->
      Triple(header, meta, isBlocked)
    },
  ) { (tid, addr, simSlot, sims), (header, meta, isBlocked) ->
    SmsThreadUiState(
      threadId = tid,
      address = addr,
      displayName = header.first.ifBlank { addr },
      photoUri = header.second,
      contactId = header.third,
      isReadOnly = SmsSenderClassifier.isReadOnlySender(addr),
      isPinned = meta?.isPinned == true,
      isArchived = meta?.isArchived == true,
      isBlocked = isBlocked,
      activeSims = sims,
      selectedSimSlot = meta?.preferredSimSlot ?: simSlot,
    )
  }.flowOn(Dispatchers.Default)
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = SmsThreadUiState(
        threadId = initialThreadId,
        address = initialAddress,
        displayName = initialAddress,
      ),
    )

  private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

  init {
    contactsRepository.ensureObserverStarted()
    blocklistRepository.ensureKeysObserverStarted()
    initializeThread()
    observeDraftPersistence()
    observePendingThreadCreation()
  }

  fun syncRouteArgs(threadId: Long, address: String, body: String) {
    val curTid = _threadId.value
    val curAddr = _address.value
    val region = normalizer.defaultRegion()
    val sameThread = SmsThreadRouteMatcher.isSameThread(
      routeThreadId = threadId,
      routeAddress = address,
      currentThreadId = curTid,
      currentAddress = curAddr,
      comparisonKeyOf = { normalizer.comparisonKey(it, region) },
      e164Of = { normalizer.normalizeToE164(it, region) },
      hasConflictingE164 = normalizer::hasConflictingE164,
    )
    if (sameThread) {
      if (body.isNotBlank() && draftText.isBlank()) {
        onDraftChange(body)
      }
      return
    }
    if (!isDeleted && curTid > 0L && draftText != lastPersistedDraft) {
      val prevTid = curTid
      val prevDraft = draftText
      viewModelScope.launch { smsRepository.setDraftText(prevTid, prevDraft) }
    }
    isDeleted = false
    isSendingMessage = false
    lastPersistedDraft = ""
    _threadId.value = threadId
    _address.value = address
    draftText = body
    _draftText.value = body
    initJob?.cancel()
    initJob = viewModelScope.launch {
      loadThreadMetadataAndMarkRead(targetThreadId = threadId, initialAddressArg = address, initialBodyArg = body)
    }
  }

  private fun observePendingThreadCreation() {
    viewModelScope.launch {
      smsRepository.observeSmsChanges().collect {
        val currentTid = _threadId.value
        val addr = _address.value.trim()
        if (currentTid <= 0L && addr.isNotBlank()) {
          val resolvedTid = smsRepository.findThreadIdByAddress(addr) ?: -1L
          if (resolvedTid > 0L) {
            _threadId.value = resolvedTid
            if (isThreadScreenActive) {
              notificationManager.setThreadActive(resolvedTid, addr, true)
              smsRepository.markThreadRead(resolvedTid)
              notificationManager.cancelForThread(resolvedTid, addr)
            }
          }
        }
      }
    }
  }

  @OptIn(FlowPreview::class)
  private fun observeDraftPersistence() {
    viewModelScope.launch {
      _draftText
        .drop(1)
        .debounce(350L)
        .collect { text ->
          val tid = _threadId.value
          if (!isDeleted && tid > 0L) {
            smsRepository.setDraftText(tid, text)
            lastPersistedDraft = text
          }
        }
    }
  }

  private fun initializeThread() {
    initJob?.cancel()
    initJob = viewModelScope.launch {
      loadThreadMetadataAndMarkRead(initialThreadId, initialAddress, initialBody)
    }
  }

  private suspend fun loadThreadMetadataAndMarkRead(
    targetThreadId: Long,
    initialAddressArg: String,
    initialBodyArg: String,
  ) {
    var addr = initialAddressArg
    var tid = targetThreadId
    if (addr.isBlank() && tid > 0L) {
      addr = smsRepository.findThreadAddress(tid).orEmpty()
      _address.value = addr
    }
    if (tid <= 0L && addr.isNotBlank()) {
      tid = smsRepository.findThreadIdByAddress(addr) ?: -1L
      if (tid > 0L) {
        _threadId.value = tid
      }
    }

    if (tid > 0L && initialBodyArg.isBlank()) {
      val savedDraft = smsRepository.getThreadMeta(tid)?.draftText.orEmpty()
      lastPersistedDraft = savedDraft
      if (savedDraft.isNotEmpty() && draftText.isEmpty()) {
        draftText = savedDraft
        _draftText.value = savedDraft
      }
    }

    val prefs = appPreferences.settingsFlow.first()
    val sims = simManager.getActiveSimsAsync()
    _activeSims.value = sims
    val defaultSlot = sims.firstOrNull()?.slotNumber ?: 1
    _selectedSimSlot.value = when (prefs.defaultSim) {
      DefaultSimPreference.SIM_2 -> sims.firstOrNull { it.slotNumber == 2 }?.slotNumber ?: defaultSlot
      DefaultSimPreference.SIM_1 -> sims.firstOrNull { it.slotNumber == 1 }?.slotNumber ?: defaultSlot
      DefaultSimPreference.ASK -> defaultSlot
    }

    if (tid > 0L && isThreadScreenActive) {
      notificationManager.setThreadActive(tid, addr, true)
      smsRepository.markThreadRead(tid)
      notificationManager.cancelForThread(tid, addr)
    }
  }

  fun onMarkReadIfNeeded() {
    if (!isThreadScreenActive) return
    val tid = _threadId.value
    val addr = _address.value
    if (tid > 0L) {
      viewModelScope.launch {
        smsRepository.markThreadRead(tid)
        notificationManager.cancelForThread(tid, addr)
      }
    }
  }

  fun setThreadActive(active: Boolean) {
    isThreadScreenActive = active
    val tid = _threadId.value
    val addr = _address.value
    notificationManager.setThreadActive(tid, addr, active)
    if (active && tid > 0L) {
      viewModelScope.launch {
        smsRepository.markThreadRead(tid)
        notificationManager.cancelForThread(tid, addr)
      }
    }
  }

  override fun onCleared() {
    isThreadScreenActive = false
    notificationManager.setThreadActive(_threadId.value, _address.value, false)
    val tid = _threadId.value
    val pendingDraft = draftText
    if (!isDeleted && tid > 0L && pendingDraft != lastPersistedDraft) {
      CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        smsRepository.setDraftText(tid, pendingDraft)
      }
    }
    super.onCleared()
  }

  fun onDraftChange(text: String) {
    draftText = text
    _draftText.value = text
  }

  fun cycleSelectedSim() {
    val sims = _activeSims.value
    if (sims.size < 2) return
    val current = uiState.value.selectedSimSlot
    val nextIndex = (sims.indexOfFirst { it.slotNumber == current } + 1) % sims.size
    val next = sims[nextIndex].slotNumber
    _selectedSimSlot.value = next
    val tid = _threadId.value
    if (tid > 0L) {
      viewModelScope.launch { smsRepository.setPreferredSimSlot(tid, next) }
    }
  }

  fun sendMessage(onResultError: (Boolean) -> Unit = {}) {
    if (isSendingMessage) return
    val body = draftText.trim()
    val addr = _address.value.trim()
    if (body.isEmpty() || addr.isEmpty() || SmsSenderClassifier.isReadOnlySender(addr)) return

    isSendingMessage = true
    viewModelScope.launch {
      try {
        val sims = _activeSims.value.ifEmpty {
          simManager.getActiveSimsAsync().also { _activeSims.value = it }
        }
        val slot = uiState.value.selectedSimSlot
        val subId = sims.firstOrNull { it.slotNumber == slot }?.subscriptionId
          ?: sims.firstOrNull()?.subscriptionId

        when (smsSender.sendSms(addr, body, subId)) {
          is SmsSendResult.Sent -> {
            if (draftText.trim() == body) {
              draftText = ""
              _draftText.value = ""
            }
            val tid = if (_threadId.value > 0L) {
              _threadId.value
            } else {
              smsRepository.getOrCreateThreadId(addr).also { newTid ->
                if (newTid > 0L) _threadId.value = newTid
              }
            }
            if (tid > 0L) {
              smsRepository.setDraftText(tid, "")
              lastPersistedDraft = ""
            }
          }
          SmsSendResult.DefaultRoleRequired -> onResultError(true)
          SmsSendResult.Failed -> onResultError(false)
        }
      } finally {
        isSendingMessage = false
      }
    }
  }

  fun retryFailedMessage(msg: SmsMessageUi, onResultError: (Boolean) -> Unit = {}) {
    if (!retryingIds.add(msg.id)) return
    viewModelScope.launch {
      try {
        val sims = _activeSims.value.ifEmpty {
          simManager.getActiveSimsAsync().also { _activeSims.value = it }
        }
        val slot = msg.simSlot ?: uiState.value.selectedSimSlot
        val subId = sims.firstOrNull { it.slotNumber == slot }?.subscriptionId
          ?: sims.firstOrNull()?.subscriptionId
        when (smsSender.retrySms(msg.id, msg.address, msg.body, subId)) {
          is SmsSendResult.Sent -> Unit
          SmsSendResult.DefaultRoleRequired -> onResultError(true)
          SmsSendResult.Failed -> onResultError(false)
        }
      } finally {
        retryingIds.remove(msg.id)
      }
    }
  }

  fun deleteMessage(messageId: Long, onResult: (Boolean) -> Unit = {}) {
    viewModelScope.launch {
      onResult(smsRepository.deleteMessage(messageId))
    }
  }

  fun togglePin() {
    val tid = _threadId.value
    if (tid <= 0L) return
    viewModelScope.launch {
      smsRepository.setPinned(tid, !uiState.value.isPinned)
    }
  }

  fun toggleArchive() {
    val tid = _threadId.value
    if (tid <= 0L) return
    viewModelScope.launch {
      smsRepository.setArchived(tid, !uiState.value.isArchived)
    }
  }

  fun deleteThread(onResult: (Boolean) -> Unit) {
    val tid = _threadId.value
    if (tid <= 0L) {
      isDeleted = true
      lastPersistedDraft = draftText
      onResult(true)
      return
    }
    viewModelScope.launch {
      val ok = smsRepository.deleteThread(tid)
      if (ok) {
        isDeleted = true
        lastPersistedDraft = draftText
        notificationManager.cancelForThread(tid, _address.value)
      }
      onResult(ok)
    }
  }

  fun toggleBlock(onResult: (Boolean, BlockActionResult?) -> Unit) {
    val addr = _address.value
    if (addr.isBlank()) return
    viewModelScope.launch {
      val (blocked, result) = blocklistRepository.toggleBlockNumbers(listOf(addr))
      onResult(blocked, result)
    }
  }
}
