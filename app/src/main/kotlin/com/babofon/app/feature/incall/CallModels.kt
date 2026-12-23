package com.babofon.app.feature.incall

import android.bluetooth.BluetoothDevice
import android.telecom.CallAudioState
import android.telecom.PhoneAccountHandle
import androidx.compose.runtime.Immutable

enum class CallStatus {
  SELECT_PHONE_ACCOUNT,
  CONNECTING,
  DIALING,
  RINGING,
  ACTIVE,
  HOLDING,
  DISCONNECTING,
  DISCONNECTED,
}

@Immutable
data class ActiveCallUi(
  val callId: Int,
  val displayName: String,
  val phoneNumber: String,
  val photoUri: String? = null,
  val status: CallStatus,
  val connectTimeMillis: Long = 0L,
  val simSlot: Int? = null,
  val canHold: Boolean = false,
  val canMerge: Boolean = false,
  val availableAccounts: List<PhoneAccountHandle> = emptyList(),
)

@Immutable
data class BluetoothDeviceUi(
  val name: String,
  val address: String,
  val device: BluetoothDevice,
)

@Immutable
data class CallAudioUi(
  val isMuted: Boolean = false,
  val route: Int = CallAudioState.ROUTE_EARPIECE,
  val supportedRouteMask: Int = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER,
  val activeBluetoothAddress: String? = null,
  val bluetoothDevices: List<BluetoothDeviceUi> = emptyList(),
) {
  val isSpeakerOn: Boolean
    get() = (route and CallAudioState.ROUTE_SPEAKER) != 0

  val isBluetoothOn: Boolean
    get() = (route and CallAudioState.ROUTE_BLUETOOTH) != 0

  val supportsBluetooth: Boolean
    get() = (supportedRouteMask and CallAudioState.ROUTE_BLUETOOTH) != 0 || bluetoothDevices.isNotEmpty()
}

@Immutable
data class InCallUiState(
  val calls: List<ActiveCallUi> = emptyList(),
  val audio: CallAudioUi = CallAudioUi(),
  val dismissUiSeq: Long = 0L,
  val lastDismissedByIgnoreElapsedMs: Long = 0L,
) {
  val primaryCall: ActiveCallUi?
    get() = calls.firstOrNull { it.status == CallStatus.RINGING }
      ?: calls.firstOrNull { it.status == CallStatus.SELECT_PHONE_ACCOUNT }
      ?: calls.firstOrNull { it.status == CallStatus.ACTIVE }
      ?: calls.firstOrNull { it.status == CallStatus.DIALING }
      ?: calls.firstOrNull { it.status == CallStatus.CONNECTING }
      ?: calls.firstOrNull()

  val secondaryCall: ActiveCallUi?
    get() {
      val primary = primaryCall ?: return null
      return calls.firstOrNull { it.callId != primary.callId }
    }

  val hasActiveOrOngoingCall: Boolean
    get() = calls.any { it.status != CallStatus.DISCONNECTED }
}

object InCallVisibilityPolicy {
  fun shouldHideIgnoredCall(
    callId: Int,
    isRinging: Boolean,
    isDisconnectingOrDisconnected: Boolean,
    ignoredCallIds: Set<Int>,
  ): Boolean = (isRinging || isDisconnectingOrDisconnected) && ignoredCallIds.contains(callId)

  fun shouldAutoSilenceUnknownCaller(
    silentUnknownEnabled: Boolean,
    isRinging: Boolean,
    isEmergencyCallback: Boolean,
    isSavedContact: Boolean,
  ): Boolean = silentUnknownEnabled && isRinging && !isEmergencyCallback && !isSavedContact

  fun nextDismissUiSeq(currentSeq: Long, dismissIfEmpty: Boolean, visibleCallsEmpty: Boolean): Long =
    if (dismissIfEmpty && visibleCallsEmpty) currentSeq + 1L else currentSeq
}

object CallDurationFormatter {
  fun formatSeconds(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val seconds = safe % 60L
    return if (hours > 0L) {
      String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
      String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
    }
  }
}
