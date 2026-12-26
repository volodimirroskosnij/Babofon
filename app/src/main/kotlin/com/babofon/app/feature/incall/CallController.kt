package com.babofon.app.feature.incall

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.DisconnectCause
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.PhoneAccountSuggestion
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import androidx.core.app.ServiceCompat
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.common.DiagnosticsReportBuilder
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.di.ApplicationScope
import com.babofon.app.core.di.IoDispatcher
import com.babofon.app.core.di.MainDispatcher
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.core.telecom.SimManager
import com.babofon.app.data.calllog.CallLogRepository
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.data.editor.ScreenLayoutRepository
import com.babofon.app.ui.editor.IncomingCallLayoutConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
  private val callFlashSuppressor: CallFlashSuppressor,
  private val ignoredCallTracker: IgnoredCallTracker,
  private val callLogRepository: CallLogRepository,
  private val appPreferences: AppPreferences,
  private val screenLayoutRepository: ScreenLayoutRepository,
  @ApplicationScope private val scope: CoroutineScope,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
  @MainDispatcher private val mainDispatcher: CoroutineDispatcher,
) {
  private val mainHandler = Handler(Looper.getMainLooper())

  private val callIds = IdentityHashMap<Call, Int>()
  private val callIdSeq = AtomicInteger(1)
  private val activeCalls = LinkedHashMap<Int, Call>()
  private val callbacks = HashMap<Int, Call.Callback>()
  private val contactOverrides = ConcurrentHashMap<Int, Pair<String, String?>>()
  private val lastResolvedHandleByCallId = HashMap<Int, String>()
  private val ignoredCallIds = HashSet<Int>()
  private val pendingSilentCheckCallIds = HashSet<Int>()
  private val silentCheckStartedCallIds = HashSet<Int>()
  private val callAddedAtMillis = HashMap<Int, Long>()

  @Volatile
  private var silentUnknownCallersEnabled: Boolean = false
  @Volatile
  private var silentPrefLoaded: Boolean = false
  @Volatile
  private var cameraFlashBlockEnabled: Boolean = false
  @Volatile
  private var incomingCallLayout: IncomingCallLayoutConfig = IncomingCallLayoutConfig.Default

  private var inCallService: InCallService? = null
  private var isServiceForeground: Boolean = false

  private val _uiState = MutableStateFlow(InCallUiState())
  val uiState: StateFlow<InCallUiState> = _uiState.asStateFlow()

  init {
    scope.launch(ioDispatcher) {
      appPreferences.settingsFlow.collect { settings ->
        silentUnknownCallersEnabled = settings.silentUnknownCallersEnabled
        cameraFlashBlockEnabled = settings.cameraFlashBlockEnabled
        silentPrefLoaded = true
      }
    }
    scope.launch(ioDispatcher) {
      screenLayoutRepository.incomingCallLayout.collect { layout ->
        val changed = incomingCallLayout != layout
        incomingCallLayout = layout
        if (changed && _uiState.value.calls.any { it.status == CallStatus.RINGING }) {
          runOnMain { refreshNotifications() }
        }
      }
    }
  }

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
      @Suppress("DEPRECATION")
      runCatching { service.callAudioState }.getOrNull()?.let { onCallAudioStateChanged(it) }
    }
  }

  fun detachService(service: InCallService) {
    runOnMain {
      if (inCallService === service) {
        val hadIgnored = ignoredCallIds.isNotEmpty()
        callbacks.forEach { (id, cb) ->
          activeCalls[id]?.let { call -> runCatching { call.unregisterCallback(cb) } }
        }
        callIds.clear()
        callbacks.clear()
        activeCalls.clear()
        contactOverrides.clear()
        lastResolvedHandleByCallId.clear()
        ignoredCallIds.clear()
        pendingSilentCheckCallIds.clear()
        silentCheckStartedCallIds.clear()
        callAddedAtMillis.clear()
        callFlashSuppressor.stopSuppressing()
        if (hadIgnored && ignoredCallTracker.markAllActiveEnded()) {
          scheduleIgnoredCallLogCleanup()
        }
        _uiState.update { prev ->
          prev.copy(calls = emptyList(), audio = CallAudioUi())
        }
        notificationManager.cancelIncomingNotification()
        notificationManager.cancelOngoingNotification()
        runCatching { ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        isServiceForeground = false
        inCallService = null
      }
    }
  }

  fun onCallAdded(call: Call) {
    runOnMain {
      val callId = callIds[call] ?: callIdSeq.getAndIncrement().also { callIds[call] = it }
      activeCalls[callId] = call
      callAddedAtMillis.putIfAbsent(callId, System.currentTimeMillis())

      val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
          val wasPendingSilentCheck = (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING) &&
            pendingSilentCheckCallIds.remove(callId)
          val wasIgnored = ignoredCallIds.contains(callId)
          if (state == Call.STATE_DISCONNECTED) {
            recordDisconnectCauseForDiagnostics(call.details?.disconnectCause)
          }
          if (wasIgnored && (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)) {
            ignoredCallIds.remove(callId)
            ignoredCallTracker.markAnswered(callId)
            syncFlashSuppression()
          } else if (wasIgnored && (state == Call.STATE_DISCONNECTING || state == Call.STATE_DISCONNECTED)) {
            syncFlashSuppression()
            if (state == Call.STATE_DISCONNECTED && ignoredCallTracker.markEnded(callId)) {
              scheduleIgnoredCallLogCleanup()
            }
          }
          if (isRingingState(state) && maybeStartSilentCheck(callId, call)) {
            return
          }
          if (wasPendingSilentCheck) {
            resolveCallerInfo(callId, call)
          }
          publishState()
          if ((wasIgnored || wasPendingSilentCheck) && (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)) {
            launchInCallActivity(showDialpad = false)
          }
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
          if (!pendingSilentCheckCallIds.contains(callId)) {
            resolveCallerInfo(callId, call)
          }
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

      val state = callStateOf(call)
      if (isRingingState(state) && maybeStartSilentCheck(callId, call)) {
        return@runOnMain
      }

      resolveCallerInfo(callId, call)
      publishState()
      val isTerminal = state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING
      if (call.parent == null && !isTerminal && _uiState.value.calls.isNotEmpty()) {
        launchInCallActivity(showDialpad = false)
      }
    }
  }

  private fun maybeStartSilentCheck(callId: Int, call: Call): Boolean {
    val state = callStateOf(call)
    val isEmergencyCallback = call.details?.hasProperty(Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE) == true
    val needsSilentCheck = call.parent == null &&
      isRingingState(state) &&
      !isEmergencyCallback &&
      !ignoredCallIds.contains(callId) &&
      (!silentPrefLoaded || silentUnknownCallersEnabled) &&
      silentCheckStartedCallIds.add(callId)
    if (!needsSilentCheck) return false

    val initialRawNumber = call.details?.handle?.schemeSpecificPart?.trim().orEmpty()
    val initialIsAnonymous =
      call.details?.handlePresentation != TelecomManager.PRESENTATION_ALLOWED || initialRawNumber.isBlank()
    val callStartedAt = callAddedAtMillis[callId]
      ?: call.details?.creationTimeMillis?.takeIf { it > 0L }
      ?: System.currentTimeMillis()
    if (silentPrefLoaded && silentUnknownCallersEnabled && initialIsAnonymous) {
      ignoreCallSilently(callId, call, dismissUi = false)
      return true
    }

    pendingSilentCheckCallIds.add(callId)
    publishState()
    scope.launch(ioDispatcher) {
      val silentEnabledNow = if (silentPrefLoaded) {
        silentUnknownCallersEnabled
      } else {
        withTimeoutOrNull(800L) {
          appPreferences.settingsFlow.first()
        }?.also { settings ->
          silentUnknownCallersEnabled = settings.silentUnknownCallersEnabled
          cameraFlashBlockEnabled = settings.cameraFlashBlockEnabled
          silentPrefLoaded = true
        }?.silentUnknownCallersEnabled ?: silentUnknownCallersEnabled
      }
      // Re-read call details in case handle arrived right after STATE_NEW -> STATE_RINGING.
      val freshDetails = call.details
      val rawNumber = freshDetails?.handle?.schemeSpecificPart?.trim().orEmpty().ifBlank { initialRawNumber }
      val isAnonymous = if (freshDetails != null) {
        freshDetails.handlePresentation != TelecomManager.PRESENTATION_ALLOWED || rawNumber.isBlank()
      } else {
        initialIsAnonymous
      }

      val (isKnown, match) = if (!silentEnabledNow) {
        true to null
      } else if (isAnonymous) {
        false to null
      } else {
        withTimeoutOrNull(1_500L) {
          contactsRepository.checkIncomingCallerKnown(rawNumber)
        } ?: (true to null)
      }
      withContext(mainDispatcher) {
        val stillPending = pendingSilentCheckCallIds.remove(callId)
        val currentCall = activeCalls[callId]
        if (currentCall == null) {
          // Call disconnected/removed while contact lookup was in flight: still suppress missed alert if unknown.
          if (silentEnabledNow && !isKnown) {
            val now = System.currentTimeMillis()
            ignoredCallTracker.markIgnored(
              callId = callId,
              rawNumber = rawNumber,
              isAnonymous = isAnonymous,
              callStartedAtMillis = callStartedAt,
              nowMillis = now,
            )
            ignoredCallTracker.markEnded(callId, nowMillis = now)
            scheduleIgnoredCallLogCleanup()
          }
          return@withContext
        }
        if (!stillPending) return@withContext
        val currentState = callStateOf(currentCall)
        val currentRinging = isRingingState(currentState)
        val currentTerminal = currentState == Call.STATE_DISCONNECTED || currentState == Call.STATE_DISCONNECTING
        if (
          InCallVisibilityPolicy.shouldAutoSilenceUnknownCaller(
            silentUnknownEnabled = silentEnabledNow,
            isRinging = currentRinging,
            isEmergencyCallback = currentCall.details?.hasProperty(Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE) == true,
            isSavedContact = isKnown,
          )
        ) {
          ignoreCallSilently(callId, currentCall, dismissUi = false)
        } else if (silentEnabledNow && !isKnown && currentTerminal) {
          val now = System.currentTimeMillis()
          ignoredCallIds.add(callId)
          ignoredCallTracker.markIgnored(
            callId = callId,
            rawNumber = rawNumber,
            isAnonymous = isAnonymous,
            callStartedAtMillis = callStartedAt,
            nowMillis = now,
          )
          if (currentState == Call.STATE_DISCONNECTED) {
            ignoredCallTracker.markEnded(callId, nowMillis = now)
            scheduleIgnoredCallLogCleanup()
          }
          publishState()
        } else {
          if (match != null) {
            lastResolvedHandleByCallId[callId] = rawNumber
            contactOverrides[callId] = match.displayName to match.photoUri
            // Upgrade thumbnail to high-res asynchronously without blocking incoming UI launch.
            scope.launch(ioDispatcher) {
              val highResPhoto = contactsRepository.getContactHighResPhotoUri(match.contactId)
              if (highResPhoto != null && highResPhoto != match.photoUri) {
                withContext(mainDispatcher) {
                  if (activeCalls.containsKey(callId) && lastResolvedHandleByCallId[callId] == rawNumber) {
                    contactOverrides[callId] = match.displayName to highResPhoto
                    publishState()
                  }
                }
              }
            }
          } else {
            resolveCallerInfo(callId, currentCall)
          }
          publishState()
          if (currentCall.parent == null && !currentTerminal && _uiState.value.calls.isNotEmpty()) {
            launchInCallActivity(showDialpad = false)
          }
        }
      }
    }
    return true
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
        val resCtx = AppLocaleManager.localizedContext(context)
        audioState.supportedBluetoothDevices.map { device ->
          val safeName = runCatching { device.name }.getOrNull().orEmpty()
          BluetoothDeviceUi(
            name = safeName.ifBlank { resCtx.getString(R.string.call_action_bluetooth) },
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

  fun answerRingingCall(callId: Int = -1) {
    runOnMain {
      val ringing = findRingingCall(callId) ?: return@runOnMain
      val resolvedId = callIds[ringing]
      if (resolvedId != null && ignoredCallIds.remove(resolvedId)) {
        ignoredCallTracker.markAnswered(resolvedId)
        syncFlashSuppression()
      }
      ringing.answer(VideoProfile.STATE_AUDIO_ONLY)
    }
  }

  /** Silences ringer/flashlight and hides the incoming call locally without rejecting it on the network. */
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
      ignoreCallSilently(targetId, ringing, dismissUi = true)
    }
  }

  @SuppressLint("MissingPermission")
  private fun ignoreCallSilently(targetId: Int, ringing: Call, dismissUi: Boolean) {
    val now = System.currentTimeMillis()
    val details = ringing.details
    val rawNumber = details?.handle?.schemeSpecificPart.orEmpty()
    val isAnonymous = details?.handlePresentation != TelecomManager.PRESENTATION_ALLOWED || rawNumber.isBlank()
    val startedAt = callAddedAtMillis[targetId]
      ?: details?.creationTimeMillis?.takeIf { it > 0L }
      ?: now

    pendingSilentCheckCallIds.remove(targetId)
    ignoredCallIds.add(targetId)
    ignoredCallTracker.markIgnored(
      callId = targetId,
      rawNumber = rawNumber,
      isAnonymous = isAnonymous,
      callStartedAtMillis = startedAt,
      nowMillis = now,
    )
    runCatching {
      context.getSystemService(TelecomManager::class.java)?.silenceRinger()
    }
    callFlashSuppressor.startSuppressing(useCameraLock = cameraFlashBlockEnabled)
    notificationManager.cancelIncomingNotification()
    publishState(dismissIfEmpty = dismissUi)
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

  @Suppress("DEPRECATION")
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

  @Suppress("DEPRECATION")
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
            service.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
          }
        }
      } else {
        service.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
      }
    }
  }

  @Suppress("DEPRECATION")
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
      val visible = visibleTelecomCalls().map { it.second }
      val mergeCapable = visible.firstOrNull { it.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) }
      if (mergeCapable != null) {
        mergeCapable.mergeConference()
        return@runOnMain
      }
      val primary = pickPrimaryTelecomCall() ?: return@runOnMain
      val other = primary.conferenceableCalls.firstOrNull()
        ?: visible.firstOrNull { it !== primary && callStateOf(it) != Call.STATE_DISCONNECTED }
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
    lastResolvedHandleByCallId.remove(callId)
    pendingSilentCheckCallIds.remove(callId)
    silentCheckStartedCallIds.remove(callId)
    callAddedAtMillis.remove(callId)
    val wasIgnored = ignoredCallIds.remove(callId)
    if (wasIgnored) {
      if (ignoredCallTracker.markEnded(callId)) {
        scheduleIgnoredCallLogCleanup()
      }
    }
    syncFlashSuppression()
    publishState()
  }

  private fun syncFlashSuppression() {
    val hasIgnoredRinging = ignoredCallIds.any { id ->
      activeCalls[id]?.let { isRingingState(callStateOf(it)) } == true
    }
    if (!hasIgnoredRinging) {
      callFlashSuppressor.stopSuppressing()
    }
  }

  private fun scheduleIgnoredCallLogCleanup() {
    scope.launch(ioDispatcher) {
      val checkDelays = listOf(300L, 900L, 1800L)
      for (waitMs in checkDelays) {
        delay(waitMs)
        val now = System.currentTimeMillis()
        val alreadyRecorded = callLogRepository.getRecordedIgnoredCallIds()
        val unread = callLogRepository.loadUnreadMissedCalls()
        val recentMissed = if (unread.isEmpty()) {
          callLogRepository.findRecentMissedCallEntries(sinceMillis = now - 180_000L)
        } else {
          unread
        }
        if (recentMissed.isEmpty()) continue
        val ignoredIds = recentMissed
          .filter { entry ->
            ignoredCallTracker.isCallLogRowIgnored(
              rawNumber = entry.rawNumber,
              presentation = entry.presentation,
              callDateMillis = entry.timestampMillis,
              nowMillis = now,
            )
          }
          .map { it.id }
        val newlyMatchedIds = ignoredIds.filterNot { it in alreadyRecorded }
        if (newlyMatchedIds.isNotEmpty()) {
          callLogRepository.recordIgnoredCallEntries(newlyMatchedIds)
          callLogRepository.markCallEntriesAsRead(newlyMatchedIds)
          notificationManager.cancelSystemMissedCallsNotification()
          val unreadIdSet = unread.map { it.id }.toSet()
          if (unreadIdSet.isEmpty() || ignoredIds.containsAll(unreadIdSet)) {
            notificationManager.cancelMissedCallNotification()
          }
          break
        }
      }
    }
  }

  private fun resolveCallerInfo(callId: Int, call: Call) {
    if (call.details.handlePresentation != TelecomManager.PRESENTATION_ALLOWED) {
      lastResolvedHandleByCallId.remove(callId)
      contactOverrides.remove(callId)
      return
    }
    val rawNumber = call.details.handle?.schemeSpecificPart?.trim().orEmpty()
    if (rawNumber.isBlank()) {
      lastResolvedHandleByCallId.remove(callId)
      contactOverrides.remove(callId)
      return
    }
    if (lastResolvedHandleByCallId[callId] == rawNumber) return
    lastResolvedHandleByCallId[callId] = rawNumber
    contactOverrides.remove(callId)
    scope.launch(ioDispatcher) {
      val match = contactsRepository.findContactByPhoneWithFallback(rawNumber)
      if (match != null) {
        val highResPhotoUri = contactsRepository.getContactHighResPhotoUri(match.contactId) ?: match.photoUri
        withContext(mainDispatcher) {
          if (activeCalls.containsKey(callId) && lastResolvedHandleByCallId[callId] == rawNumber) {
            contactOverrides[callId] = match.displayName to highResPhotoUri
            publishState()
          }
        }
      }
    }
  }

  private fun publishState(dismissIfEmpty: Boolean = false) {
    val mapped = visibleTelecomCalls().map { (callId, call) -> mapCallToUi(callId, call) }
    val dismissedNow = dismissIfEmpty && mapped.isEmpty()
    _uiState.update { prev ->
      prev.copy(
        calls = mapped,
        dismissUiSeq = InCallVisibilityPolicy.nextDismissUiSeq(
          currentSeq = prev.dismissUiSeq,
          dismissIfEmpty = dismissIfEmpty,
          visibleCallsEmpty = mapped.isEmpty(),
        ),
        lastDismissedByIgnoreElapsedMs = if (dismissedNow) {
          SystemClock.elapsedRealtime()
        } else if (mapped.isNotEmpty()) {
          0L
        } else {
          prev.lastDismissedByIgnoreElapsedMs
        },
      )
    }
    refreshNotifications()
  }

  private fun refreshNotifications() {
    val state = _uiState.value
    val ringing = state.calls.firstOrNull { it.status == CallStatus.RINGING }
    if (ringing != null) {
      val layout = incomingCallLayout
      notificationManager.showIncomingCallNotification(
        call = ringing,
        answerLeftOfDecline = layout.isAnswerLeftOfDecline(),
        showIgnoreAction = layout.ignore.visible,
      )
    } else {
      notificationManager.cancelIncomingNotification()
    }

    fun isOngoingNotifStatus(status: CallStatus): Boolean =
      status == CallStatus.ACTIVE ||
        status == CallStatus.HOLDING ||
        status == CallStatus.DIALING ||
        status == CallStatus.CONNECTING

    val ongoing = state.primaryCall?.takeIf { isOngoingNotifStatus(it.status) }
      ?: state.calls.firstOrNull { isOngoingNotifStatus(it.status) }
    val service = inCallService
    if (ongoing != null && service != null) {
      val notification = notificationManager.buildOngoingCallNotification(ongoing, state.audio.isMuted)
      if (isServiceForeground) {
        notificationManager.showOngoingFallbackNotification(notification)
      } else {
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        } else {
          0
        }
        val fgResult = runCatching {
          ServiceCompat.startForeground(
            service,
            CallNotificationManager.ONGOING_NOTIFICATION_ID,
            notification,
            fgType,
          )
        }
        if (fgResult.isSuccess) {
          isServiceForeground = true
        } else {
          DiagnosticsReportBuilder.recordNonFatalEvent(
            "InCallFg",
            fgResult.exceptionOrNull()?.javaClass?.simpleName ?: "FAILED",
          )
          val fallbackNotif = notificationManager.buildOngoingCallFallbackNotification(ongoing, state.audio.isMuted)
          notificationManager.showOngoingFallbackNotification(fallbackNotif)
        }
      }
    } else if (service != null) {
      if (isServiceForeground) {
        runCatching {
          ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        isServiceForeground = false
      }
      notificationManager.cancelOngoingNotification()
    }
  }

  private fun recordDisconnectCauseForDiagnostics(cause: DisconnectCause?) {
    if (cause == null) return
    val codeName = when (cause.code) {
      DisconnectCause.LOCAL -> "LOCAL"
      DisconnectCause.REMOTE -> "REMOTE"
      DisconnectCause.CANCELED -> "CANCELED"
      DisconnectCause.MISSED -> "MISSED"
      DisconnectCause.REJECTED -> "REJECTED"
      DisconnectCause.BUSY -> "BUSY"
      DisconnectCause.ERROR -> "ERROR"
      DisconnectCause.RESTRICTED -> "RESTRICTED"
      DisconnectCause.OTHER -> "OTHER"
      DisconnectCause.CONNECTION_MANAGER_NOT_SUPPORTED -> "CONN_MGR_UNSUPPORTED"
      DisconnectCause.ANSWERED_ELSEWHERE -> "ANSWERED_ELSEWHERE"
      DisconnectCause.CALL_PULLED -> "CALL_PULLED"
      else -> "CODE_${cause.code}"
    }
    DiagnosticsReportBuilder.recordNonFatalEvent("CallEnd", codeName)
  }

  private fun mapCallToUi(callId: Int, call: Call): ActiveCallUi {
    val details = call.details
    val rawNumber = details.handle?.schemeSpecificPart.orEmpty()
    val presentation = details.handlePresentation
    val resCtx = AppLocaleManager.localizedContext(context)
    val formattedNumber = when (presentation) {
      TelecomManager.PRESENTATION_RESTRICTED -> resCtx.getString(R.string.call_private_number)
      TelecomManager.PRESENTATION_UNKNOWN -> resCtx.getString(R.string.call_unknown_number)
      TelecomManager.PRESENTATION_PAYPHONE -> resCtx.getString(R.string.call_payphone_number)
      else -> normalizer.formatForDisplay(rawNumber).ifBlank { resCtx.getString(R.string.call_unknown_number) }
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

  private fun mapCallStatus(state: Int): CallStatus = when {
    state == Call.STATE_SELECT_PHONE_ACCOUNT -> CallStatus.SELECT_PHONE_ACCOUNT
    isRingingState(state) -> CallStatus.RINGING
    state == Call.STATE_ACTIVE -> CallStatus.ACTIVE
    state == Call.STATE_HOLDING -> CallStatus.HOLDING
    state == Call.STATE_DISCONNECTING -> CallStatus.DISCONNECTING
    state == Call.STATE_DISCONNECTED -> CallStatus.DISCONNECTED
    state == Call.STATE_NEW || isAudioProcessingState(state) -> CallStatus.CONNECTING
    else -> CallStatus.DIALING
  }

  private fun isAudioProcessingState(state: Int): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && state == Call.STATE_AUDIO_PROCESSING

  private fun isRingingState(state: Int): Boolean =
    state == Call.STATE_RINGING ||
      (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && state == Call.STATE_SIMULATED_RINGING)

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
      .filter { (callId, call) ->
        call.parent == null &&
          !pendingSilentCheckCallIds.contains(callId) &&
          !isCallIgnored(callId, call)
      }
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
      ?: calls.firstOrNull {
        val st = callStateOf(it)
        st == Call.STATE_DIALING || st == Call.STATE_CONNECTING
      }
      ?: calls.firstOrNull {
        val st = callStateOf(it)
        st == Call.STATE_NEW || isAudioProcessingState(st)
      }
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
