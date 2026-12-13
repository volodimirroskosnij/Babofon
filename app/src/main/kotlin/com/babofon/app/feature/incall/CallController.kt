package com.babofon.app.feature.incall

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.PhoneAccountSuggestion
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import com.babofon.app.R
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.core.telecom.SimManager
import com.babofon.app.data.contacts.ContactsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CallController @Inject constructor(
  @ApplicationContext private val context: Context,
  private val contactsRepository: ContactsRepository,
  private val normalizer: PhoneNumberNormalizer,
  private val simManager: SimManager,
  private val notificationManager: CallNotificationManager,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val mainHandler = Handler(Looper.getMainLooper())

  private val callIds = IdentityHashMap<Call, Int>()
  private val callIdSeq = AtomicInteger(1)
  private val activeCalls = LinkedHashMap<Int, Call>()
  private val callbacks = HashMap<Int, Call.Callback>()
  private val contactOverrides = ConcurrentHashMap<Int, Pair<String, String?>>()
  private val ignoredCallIds = HashSet<Int>()

  private var inCallService: InCallService? = null

  private val _uiState = MutableStateFlow(InCallUiState())
  val uiState: StateFlow<InCallUiState> = _uiState.asStateFlow()

  private inline fun runOnMain(crossinline block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      block()
    } else {
      mainHandler.post { block() }
    }
  }

  fun attachService(service: InCallService) {
    runOnMain {
      inCallService = service
    }
  }

  fun detachService(service: InCallService) {
    runOnMain {
      if (inCallService === service) {
        callbacks.forEach { (id, cb) ->
          activeCalls[id]?.let { call -> runCatching { call.unregisterCallback(cb) } }
        }
        callIds.clear()
        callbacks.clear()
        activeCalls.clear()
        contactOverrides.clear()
        ignoredCallIds.clear()
        _uiState.value = InCallUiState()
        notificationManager.cancelIncomingNotification()
        runCatching { service.stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE) }
        inCallService = null
      }
    }
  }

  fun onCallAdded(call: Call) {
    runOnMain {
      if (call.parent != null) return@runOnMain
      val callId = callIds[call] ?: callIdSeq.getAndIncrement().also { callIds[call] = it }
      activeCalls[callId] = call

      val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
          val wasIgnored = ignoredCallIds.contains(callId)
          if (wasIgnored && (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)) {
            ignoredCallIds.remove(callId)
          }
          publishState()
          if (wasIgnored && (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)) {
            launchInCallActivity(showDialpad = false)
          }
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
          resolveCallerInfo(callId, call)
          publishState()
        }

        override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: MutableList<Call>) {
          publishState()
        }

        override fun onParentChanged(call: Call, parent: Call?) {
          publishState()
        }

        override fun onCallDestroyed(call: Call) {
          removeCall(call)
        }
      }
      callbacks[callId] = callback
      call.registerCallback(callback)
      resolveCallerInfo(callId, call)
      publishState()
      if (_uiState.value.calls.isNotEmpty()) {
        launchInCallActivity(showDialpad = false)
      }
    }
  }

  fun onCallRemoved(call: Call) {
    runOnMain {
      removeCall(call)
    }
  }

  @SuppressLint("MissingPermission")
  fun onCallAudioStateChanged(audioState: CallAudioState?) {
    if (audioState == null) return
    val btDevices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching {
        audioState.supportedBluetoothDevices.map { device ->
          val safeName = runCatching { device.name }.getOrNull().orEmpty()
          BluetoothDeviceUi(
            name = safeName.ifBlank { context.getString(R.string.call_action_bluetooth) },
            address = device.address.orEmpty(),
            device = device,
          )
        }
      }.getOrDefault(emptyList())
    } else {
      emptyList()
    }

    val activeBtAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { audioState.activeBluetoothDevice?.address }.getOrNull()
    } else {
      null
    }

    runOnMain {
      _uiState.update { state ->
        state.copy(
          audio = CallAudioUi(
            isMuted = audioState.isMuted,
            route = audioState.route,
            supportedRouteMask = audioState.supportedRouteMask,
            activeBluetoothAddress = activeBtAddress,
            bluetoothDevices = btDevices,
          ),
        )
      }
      refreshNotifications()
    }
  }

  fun answerRingingCall(callId: Int = -1, launchUi: Boolean = false) {
    runOnMain {
      val ringing = findRingingCall(callId) ?: return@runOnMain
      val resolvedId = callIds[ringing]
      if (resolvedId != null) {
        ignoredCallIds.remove(resolvedId)
      }
      ringing.answer(VideoProfile.STATE_AUDIO_ONLY)
      if (launchUi) {
        launchInCallActivity(showDialpad = false)
      }
    }
  }

  /** Silences and hides the incoming call locally without rejecting it on the network. */
  @SuppressLint("MissingPermission")
  fun ignoreRingingCall(callId: Int = -1) {
    runOnMain {
      val ringing = if (callId > 0) {
        activeCalls[callId]?.takeIf { isRingingState(callStateOf(it)) }
      } else {
        null
      } ?: visibleTelecomCalls().firstOrNull { isRingingState(callStateOf(it.second)) }?.second
        ?: activeCalls.values.firstOrNull { isRingingState(callStateOf(it)) }
        ?: return@runOnMain

      val targetId = callIds[ringing] ?: return@runOnMain
      ignoredCallIds.add(targetId)
      runCatching {
        context.getSystemService(TelecomManager::class.java)?.silenceRinger()
      }
      notificationManager.cancelIncomingNotification()
      publishState(dismissIfEmpty = true)
    }
  }

  fun declineRingingCall(callId: Int = -1) {
    runOnMain {
      val ringing = findRingingCall(callId) ?: return@runOnMain
      ringing.reject(false, null)
    }
  }

  private fun findRingingCall(callId: Int): Call? =
    if (callId > 0) {
      activeCalls[callId]?.takeIf { isRingingState(callStateOf(it)) }
    } else {
      null
    } ?: visibleTelecomCalls().firstOrNull { isRingingState(callStateOf(it.second)) }?.second

  fun disconnectPrimaryCall() {
    runOnMain {
      val target = pickPrimaryTelecomCall() ?: return@runOnMain
      if (isRingingState(callStateOf(target))) {
        target.reject(false, null)
      } else {
        target.disconnect()
      }
    }
  }

  fun disconnectOngoingOrPrimaryCall() {
    runOnMain {
      val visible = visibleTelecomCalls().map { it.second }
      val target = visible.firstOrNull {
        val st = callStateOf(it)
        !isRingingState(st) && st != Call.STATE_DISCONNECTED
      } ?: pickPrimaryTelecomCall() ?: return@runOnMain
      if (isRingingState(callStateOf(target))) {
        target.reject(false, null)
      } else {
        target.disconnect()
      }
    }
  }

  fun disconnectCall(callId: Int) {
    runOnMain {
      val target = activeCalls[callId] ?: return@runOnMain
      if (isRingingState(callStateOf(target))) {
        target.reject(false, null)
      } else {
        target.disconnect()
      }
    }
  }

  fun toggleMute() {
    runOnMain {
      val service = inCallService ?: return@runOnMain
      service.setMuted(!_uiState.value.audio.isMuted)
    }
  }

  fun toggleSpeaker() {
    runOnMain {
      val service = inCallService ?: return@runOnMain
      val nextRoute = if (_uiState.value.audio.isSpeakerOn) {
        CallAudioState.ROUTE_WIRED_OR_EARPIECE
      } else {
        CallAudioState.ROUTE_SPEAKER
      }
      service.setAudioRoute(nextRoute)
    }
  }

  fun routeBluetooth(device: BluetoothDevice? = null) {
    runOnMain {
      val service = inCallService ?: return@runOnMain
      if (_uiState.value.audio.isBluetoothOn && device == null) {
        service.setAudioRoute(CallAudioState.ROUTE_WIRED_OR_EARPIECE)
        return@runOnMain
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        if (device != null) {
          service.requestBluetoothAudio(device)
        } else {
          val firstBt = _uiState.value.audio.bluetoothDevices.firstOrNull()?.device
          if (firstBt != null) {
            service.requestBluetoothAudio(firstBt)
          } else {
            @Suppress("DEPRECATION")
            service.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
          }
        }
      } else {
        @Suppress("DEPRECATION")
        service.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
      }
    }
  }

  fun routeToEarpiece() {
    runOnMain {
      inCallService?.setAudioRoute(CallAudioState.ROUTE_WIRED_OR_EARPIECE)
    }
  }

  fun toggleHold() {
    runOnMain {
      val primary = pickPrimaryTelecomCall()
      val target = primary?.takeIf {
        val st = callStateOf(it)
        st == Call.STATE_ACTIVE || st == Call.STATE_HOLDING
      } ?: visibleTelecomCalls().map { it.second }.firstOrNull {
        val st = callStateOf(it)
        st == Call.STATE_ACTIVE || st == Call.STATE_HOLDING
      } ?: return@runOnMain
      if (callStateOf(target) == Call.STATE_HOLDING) {
        target.unhold()
      } else {
        target.hold()
      }
    }
  }

  fun swapCalls() {
    runOnMain {
      val calls = visibleTelecomCalls().map { it.second }
      val primary = pickPrimaryTelecomCall()
      val ringing = calls.firstOrNull { isRingingState(callStateOf(it)) }
      val holding = calls.firstOrNull { it !== primary && callStateOf(it) == Call.STATE_HOLDING }
        ?: calls.firstOrNull { callStateOf(it) == Call.STATE_HOLDING }
      val active = calls.firstOrNull { callStateOf(it) == Call.STATE_ACTIVE }
      when {
        ringing != null && active != null -> ringing.answer(VideoProfile.STATE_AUDIO_ONLY)
        holding != null -> holding.unhold()
        active != null -> active.hold()
      }
    }
  }

  fun mergeCalls() {
    runOnMain {
      val primary = pickPrimaryTelecomCall() ?: return@runOnMain
      if (primary.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) {
        primary.mergeConference()
        return@runOnMain
      }
      val other = primary.conferenceableCalls.firstOrNull()
        ?: visibleTelecomCalls().map { it.second }.firstOrNull { it !== primary && callStateOf(it) != Call.STATE_DISCONNECTED }
        ?: return@runOnMain
      primary.conference(other)
    }
  }

  fun selectPhoneAccount(callId: Int, handle: PhoneAccountHandle) {
    runOnMain {
      activeCalls[callId]?.phoneAccountSelected(handle, false)
    }
  }

  fun startDtmfTone(digit: Char) {
    runOnMain {
      val active = visibleTelecomCalls().map { it.second }.firstOrNull { callStateOf(it) == Call.STATE_ACTIVE }
        ?: pickPrimaryTelecomCall()
        ?: return@runOnMain
      active.playDtmfTone(digit)
    }
  }

  fun stopDtmfTone() {
    runOnMain {
      val active = visibleTelecomCalls().map { it.second }.firstOrNull { callStateOf(it) == Call.STATE_ACTIVE }
        ?: pickPrimaryTelecomCall()
        ?: return@runOnMain
      active.stopDtmfTone()
    }
  }

  fun hasAnyTelecomCalls(): Boolean = activeCalls.isNotEmpty()

  fun openInCallScreen(showDialpad: Boolean = false) {
    runOnMain {
      if (_uiState.value.calls.isNotEmpty()) {
        launchInCallActivity(showDialpad = showDialpad)
      }
    }
  }

  private fun removeCall(call: Call) {
    val callId = callIds.remove(call) ?: return
    callbacks.remove(callId)?.let { runCatching { call.unregisterCallback(it) } }
    activeCalls.remove(callId)
    contactOverrides.remove(callId)
    ignoredCallIds.remove(callId)
    publishState()
  }

  private fun resolveCallerInfo(callId: Int, call: Call) {
    if (call.details.handlePresentation != TelecomManager.PRESENTATION_ALLOWED) return
    val rawNumber = call.details.handle?.schemeSpecificPart.orEmpty()
    if (rawNumber.isBlank()) return
    scope.launch(Dispatchers.IO) {
      val match = contactsRepository.findContactByPhone(rawNumber)
      if (match != null) {
        val highResPhotoUri = contactsRepository.getContactHighResPhotoUri(match.contactId) ?: match.photoUri
        launch(Dispatchers.Main.immediate) {
          if (activeCalls.containsKey(callId)) {
            contactOverrides[callId] = match.displayName to highResPhotoUri
            publishState()
          }
        }
      }
    }
  }

  private fun publishState(dismissIfEmpty: Boolean = false) {
    val mapped = visibleTelecomCalls().map { (callId, call) -> mapCallToUi(callId, call) }
    _uiState.update { prev ->
      prev.copy(
        calls = mapped,
        dismissUiSeq = InCallVisibilityPolicy.nextDismissUiSeq(
          currentSeq = prev.dismissUiSeq,
          dismissIfEmpty = dismissIfEmpty,
          visibleCallsEmpty = mapped.isEmpty(),
        ),
      )
    }
    refreshNotifications()
  }

  private fun refreshNotifications() {
    val state = _uiState.value
    val ringing = state.calls.firstOrNull { it.status == CallStatus.RINGING }
    if (ringing != null) {
      notificationManager.showIncomingCallNotification(ringing)
    } else {
      notificationManager.cancelIncomingNotification()
    }

    val ongoing = state.primaryCall?.takeIf {
      it.status != CallStatus.DISCONNECTED && it.status != CallStatus.RINGING
    } ?: state.calls.firstOrNull {
      it.status != CallStatus.DISCONNECTED && it.status != CallStatus.RINGING
    }
    val service = inCallService
    if (ongoing != null && service != null) {
      val notification = notificationManager.buildOngoingCallNotification(ongoing, state.audio.isMuted)
      runCatching {
        service.startForeground(CallNotificationManager.ONGOING_NOTIFICATION_ID, notification)
      }
    } else if (service != null) {
      runCatching {
        service.stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE)
      }
    }
  }

  private fun mapCallToUi(callId: Int, call: Call): ActiveCallUi {
    val details = call.details
    val rawNumber = details.handle?.schemeSpecificPart.orEmpty()
    val presentation = details.handlePresentation
    val formattedNumber = when (presentation) {
      TelecomManager.PRESENTATION_RESTRICTED -> context.getString(R.string.call_private_number)
      TelecomManager.PRESENTATION_UNKNOWN -> context.getString(R.string.call_unknown_number)
      TelecomManager.PRESENTATION_PAYPHONE -> context.getString(R.string.call_payphone_number)
      else -> normalizer.formatForDisplay(rawNumber).ifBlank { context.getString(R.string.call_unknown_number) }
    }

    val resolved = contactOverrides[callId]
    val displayName = resolved?.first
      ?: details.callerDisplayName?.takeIf { it.isNotBlank() }
      ?: formattedNumber

    val callState = callStateOf(call)
    val availableAccounts = if (callState == Call.STATE_SELECT_PHONE_ACCOUNT) {
      extractAvailableAccounts(details)
    } else {
      emptyList()
    }

    return ActiveCallUi(
      callId = callId,
      displayName = displayName,
      phoneNumber = formattedNumber,
      photoUri = resolved?.second,
      status = mapCallStatus(callState),
      connectTimeMillis = details.connectTimeMillis,
      simSlot = simManager.resolveSimSlot(details.accountHandle?.id, details.accountHandle),
      canHold = details.can(Call.Details.CAPABILITY_HOLD) || details.can(Call.Details.CAPABILITY_SUPPORT_HOLD),
      canMerge = details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) || call.conferenceableCalls.isNotEmpty(),
      availableAccounts = availableAccounts,
    )
  }

  @Suppress("DEPRECATION")
  private fun extractAvailableAccounts(details: Call.Details): List<PhoneAccountHandle> {
    val extras = details.intentExtras ?: return emptyList()
    val direct = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      extras.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS, PhoneAccountHandle::class.java)
    } else {
      extras.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS)
    }.orEmpty()
    if (direct.isNotEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return direct
    val suggestions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      extras.getParcelableArrayList(Call.EXTRA_SUGGESTED_PHONE_ACCOUNTS, PhoneAccountSuggestion::class.java)
    } else {
      extras.getParcelableArrayList<PhoneAccountSuggestion>(Call.EXTRA_SUGGESTED_PHONE_ACCOUNTS)
    }.orEmpty()
    return suggestions.mapNotNull { it.phoneAccountHandle }
  }

  private fun mapCallStatus(state: Int): CallStatus = when (state) {
    Call.STATE_SELECT_PHONE_ACCOUNT -> CallStatus.SELECT_PHONE_ACCOUNT
    Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> CallStatus.RINGING
    Call.STATE_ACTIVE -> CallStatus.ACTIVE
    Call.STATE_HOLDING -> CallStatus.HOLDING
    Call.STATE_DISCONNECTING -> CallStatus.DISCONNECTING
    Call.STATE_DISCONNECTED -> CallStatus.DISCONNECTED
    Call.STATE_NEW, Call.STATE_AUDIO_PROCESSING -> CallStatus.CONNECTING
    else -> CallStatus.DIALING
  }

  private fun isRingingState(state: Int): Boolean =
    state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING

  private fun isCallIgnored(callId: Int, call: Call): Boolean {
    val state = callStateOf(call)
    return InCallVisibilityPolicy.shouldHideIgnoredCall(
      callId = callId,
      isRinging = isRingingState(state),
      isDisconnectingOrDisconnected = state == Call.STATE_DISCONNECTING || state == Call.STATE_DISCONNECTED,
      ignoredCallIds = ignoredCallIds,
    )
  }

  private fun visibleTelecomCalls(): List<Pair<Int, Call>> =
    activeCalls.entries
      .filter { (callId, call) -> call.parent == null && !isCallIgnored(callId, call) }
      .map { it.key to it.value }

  private fun callStateOf(call: Call): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      call.details.state
    } else {
      @Suppress("DEPRECATION")
      call.state
    }

  private fun pickPrimaryTelecomCall(): Call? {
    val calls = visibleTelecomCalls().map { it.second }
    return calls.firstOrNull { isRingingState(callStateOf(it)) }
      ?: calls.firstOrNull { callStateOf(it) == Call.STATE_SELECT_PHONE_ACCOUNT }
      ?: calls.firstOrNull { callStateOf(it) == Call.STATE_ACTIVE }
      ?: calls.firstOrNull { callStateOf(it) == Call.STATE_DIALING }
      ?: calls.firstOrNull()
  }

  private fun launchInCallActivity(showDialpad: Boolean) {
    val intent = Intent(context, InCallActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
      if (showDialpad) {
        putExtra(InCallActivity.EXTRA_SHOW_DIALPAD, true)
      }
    }
    runCatching { context.startActivity(intent) }
  }
}
