package com.babofon.app.feature.incall

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.telecom.CallAudioState
import android.telecom.TelecomManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.datastore.UserSettings
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.EnlargedContactPhotoBanner
import com.babofon.app.core.designsystem.SimBadge
import com.babofon.app.core.model.ThemeMode
import com.babofon.app.data.updates.GitHubUpdateRepository
import com.babofon.app.ui.theme.BabofonBrandLogo
import com.babofon.app.ui.theme.BabofonTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class InCallActivity : ComponentActivity() {

  companion object {
    const val EXTRA_SHOW_DIALPAD = "extra_show_dialpad"
    const val EXTRA_ANSWER_CALL_ID = "extra_answer_call_id"
  }

  @Inject lateinit var callController: CallController
  @Inject lateinit var appPreferences: AppPreferences
  @Inject lateinit var gitHubUpdateRepository: GitHubUpdateRepository

  private var proximityWakeLock: PowerManager.WakeLock? = null
  private var isActivityStarted: Boolean = false
  private var requestedShowDialpad by mutableStateOf(false)

  override fun attachBaseContext(newBase: Context) {
    super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    handleIncomingIntent(intent)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
          WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
      )
    }
    WindowCompat.setDecorFitsSystemWindows(window, false)
    window.statusBarColor = Color.TRANSPARENT
    window.navigationBarColor = Color.TRANSPARENT

    val powerManager = getSystemService(PowerManager::class.java)
    if (powerManager != null && powerManager.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
      proximityWakeLock = powerManager.newWakeLock(
        PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
        "Babofon:Proximity",
      )
    }

    setContent {
      val uiState by callController.uiState.collectAsStateWithLifecycle()
      val settledSettings by appPreferences.settingsFlow.collectAsStateWithLifecycle(initialValue = null)
      val remotePacks by gitHubUpdateRepository.remoteThemePacks.collectAsStateWithLifecycle()

      val initialDismissSeq = remember { uiState.dismissUiSeq }
      val recentlyDismissedByIgnore = uiState.calls.isEmpty() &&
        uiState.lastDismissedByIgnoreElapsedMs > 0L &&
        (SystemClock.elapsedRealtime() - uiState.lastDismissedByIgnoreElapsedMs) < 3_000L
      var suppressedEndScreen by remember { mutableStateOf(recentlyDismissedByIgnore) }

      LaunchedEffect(uiState.dismissUiSeq, uiState.calls, recentlyDismissedByIgnore) {
        if (uiState.calls.isEmpty() && (uiState.dismissUiSeq > initialDismissSeq || recentlyDismissedByIgnore)) {
          suppressedEndScreen = true
          finish()
        }
      }

      var hadCall by remember { mutableStateOf(false) }
      LaunchedEffect(uiState.calls, uiState.dismissUiSeq, recentlyDismissedByIgnore) {
        if (uiState.calls.isNotEmpty()) {
          hadCall = true
          suppressedEndScreen = false
        } else if (uiState.dismissUiSeq <= initialDismissSeq && !recentlyDismissedByIgnore) {
          delay(if (hadCall) 350L else 1200L)
          if (callController.uiState.value.calls.isEmpty()) {
            finish()
          }
        }
      }

      LaunchedEffect(
        uiState.primaryCall?.callId,
        uiState.primaryCall?.status,
        uiState.audio.route,
        uiState.calls.isEmpty(),
      ) {
        if (isActivityStarted) {
          updateProximityAndScreenFlags(uiState)
        }
      }

      val settings = settledSettings ?: UserSettings()
      BabofonTheme(
        themeMode = ThemeMode.DARK,
        themePackId = settings.themePackId,
        remotePacks = remotePacks,
        festiveBackgroundEnabled = settings.festiveBackgroundEnabled,
        snowfallEnabled = settings.snowfallEnabled,
        garlandEnabled = false,
        compactEffects = true,
      ) {
        InCallScreen(
          uiState = uiState,
          suppressedEndScreen = suppressedEndScreen || (uiState.calls.isEmpty() && uiState.dismissUiSeq > initialDismissSeq),
          enlargedContactPhoto = settings.enlargedContactPhoto,
          initialShowKeypad = requestedShowDialpad,
          onDialpadHandled = { requestedShowDialpad = false },
          onAnswer = callController::answerRingingCall,
          onIgnore = { callController.ignoreRingingCall(uiState.primaryCall?.callId ?: -1) },
          onDecline = callController::declineRingingCall,
          onHangup = callController::disconnectPrimaryCall,
          onHangupSecondary = callController::disconnectCall,
          onToggleMute = callController::toggleMute,
          onToggleSpeaker = callController::toggleSpeaker,
          onRouteBluetooth = { device -> callController.routeBluetooth(device?.device) },
          onRoutePhone = callController::routeToEarpiece,
          onToggleHold = callController::toggleHold,
          onSwapCalls = callController::swapCalls,
          onMergeCalls = callController::mergeCalls,
          onDtmfDigit = { digit ->
            callController.startDtmfTone(digit)
          },
          onStopDtmf = callController::stopDtmfTone,
          onSelectPhoneAccount = { callId, handle ->
            callController.selectPhoneAccount(callId, handle)
          },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIncomingIntent(intent)
  }

  private fun handleIncomingIntent(incomingIntent: Intent?) {
    if (incomingIntent == null) return
    if (incomingIntent.getBooleanExtra(EXTRA_SHOW_DIALPAD, false)) {
      requestedShowDialpad = true
      incomingIntent.removeExtra(EXTRA_SHOW_DIALPAD)
    }
    val answerCallId = incomingIntent.getIntExtra(EXTRA_ANSWER_CALL_ID, -1)
    if (answerCallId > 0) {
      incomingIntent.removeExtra(EXTRA_ANSWER_CALL_ID)
      callController.answerRingingCall(answerCallId)
    }
  }

  override fun onStart() {
    super.onStart()
    isActivityStarted = true
    updateProximityAndScreenFlags(callController.uiState.value)
  }

  override fun onStop() {
    isActivityStarted = false
    super.onStop()
    releaseProximityLock()
  }

  override fun onDestroy() {
    releaseProximityLock()
    super.onDestroy()
  }

  private fun updateProximityAndScreenFlags(state: InCallUiState) {
    val primary = state.primaryCall
    if (primary?.status == CallStatus.RINGING) {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
      window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    val isWiredHeadset = (state.audio.route and CallAudioState.ROUTE_WIRED_HEADSET) != 0
    val needsProximity = primary != null &&
      (primary.status == CallStatus.DIALING || primary.status == CallStatus.ACTIVE) &&
      !state.audio.isSpeakerOn &&
      !state.audio.isBluetoothOn &&
      !isWiredHeadset

    if (needsProximity) {
      acquireProximityLock()
    } else {
      releaseProximityLock()
    }
  }

  private fun acquireProximityLock() {
    val lock = proximityWakeLock ?: return
    if (!lock.isHeld) {
      runCatching { lock.acquire(3 * 60 * 60 * 1000L) }
    }
  }

  private fun releaseProximityLock() {
    val lock = proximityWakeLock ?: return
    if (lock.isHeld) {
      runCatching { lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
    }
  }
}

@SuppressLint("MissingPermission")
@Composable
private fun InCallScreen(
  uiState: InCallUiState,
  suppressedEndScreen: Boolean,
  enlargedContactPhoto: Boolean,
  initialShowKeypad: Boolean,
  onDialpadHandled: () -> Unit,
  onAnswer: () -> Unit,
  onIgnore: () -> Unit,
  onDecline: () -> Unit,
  onHangup: () -> Unit,
  onHangupSecondary: (Int) -> Unit,
  onToggleMute: () -> Unit,
  onToggleSpeaker: () -> Unit,
  onRouteBluetooth: (BluetoothDeviceUi?) -> Unit,
  onRoutePhone: () -> Unit,
  onToggleHold: () -> Unit,
  onSwapCalls: () -> Unit,
  onMergeCalls: () -> Unit,
  onDtmfDigit: (Char) -> Unit,
  onStopDtmf: () -> Unit,
  onSelectPhoneAccount: (Int, android.telecom.PhoneAccountHandle) -> Unit,
) {
  val primary = uiState.primaryCall
  val secondary = uiState.secondaryCall
  val scope = rememberCoroutineScope()

  var showKeypad by rememberSaveable { mutableStateOf(initialShowKeypad) }
  var dtmfPreview by rememberSaveable { mutableStateOf("") }
  var dtmfJob by remember { mutableStateOf<Job?>(null) }
  var dtmfSeq by remember { mutableStateOf(0) }
  var showBtDialog by rememberSaveable { mutableStateOf(false) }
  var elapsedSeconds by remember { mutableStateOf(0L) }

  BackHandler(enabled = showKeypad || showBtDialog) {
    if (showBtDialog) {
      showBtDialog = false
    } else if (showKeypad) {
      showKeypad = false
    }
  }

  LaunchedEffect(initialShowKeypad) {
    if (initialShowKeypad) {
      showKeypad = true
      onDialpadHandled()
    }
  }

  LaunchedEffect(primary?.callId) {
    dtmfPreview = ""
  }

  LaunchedEffect(primary?.status) {
    if (primary?.status == CallStatus.RINGING) {
      showKeypad = false
    }
  }

  LaunchedEffect(primary?.callId, primary?.status, primary?.connectTimeMillis) {
    if (primary?.status == CallStatus.ACTIVE && primary.connectTimeMillis > 0L) {
      while (true) {
        elapsedSeconds = ((System.currentTimeMillis() - primary.connectTimeMillis) / 1000L).coerceAtLeast(0L)
        delay(500L)
      }
    } else {
      elapsedSeconds = 0L
    }
  }

  Surface(
    modifier = Modifier.fillMaxSize(),
    color = MaterialTheme.colorScheme.background,
  ) {
    if (primary == null) {
      if (suppressedEndScreen) {
        Box(modifier = Modifier.fillMaxSize())
      } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(
            text = stringResource(R.string.call_status_disconnected),
            style = MaterialTheme.typography.titleLarge,
          )
        }
      }
      return@Surface
    }

    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .systemBarsPadding(),
    ) {
      val showEnlargedBanner = enlargedContactPhoto && !showKeypad && !primary.photoUri.isNullOrBlank()
      val bannerHeight = when {
        secondary != null -> (maxHeight * 0.28f).coerceIn(130.dp, 240.dp)
        primary.status == CallStatus.RINGING -> (maxHeight * 0.48f).coerceIn(220.dp, 430.dp)
        else -> (maxHeight * 0.40f).coerceIn(160.dp, 320.dp)
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = this@BoxWithConstraints.maxHeight)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = if (showEnlargedBanner) 16.dp else 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(if (showEnlargedBanner) 8.dp else 10.dp),
        ) {
          if (secondary != null) {
            SecondaryCallCard(
              secondary = secondary,
              canMerge = primary.canMerge || secondary.canMerge,
              onSwap = onSwapCalls,
              onMerge = onMergeCalls,
              onHangup = { onHangupSecondary(secondary.callId) },
            )
            Spacer(Modifier.height(4.dp))
          }

          if (showEnlargedBanner) {
            EnlargedContactPhotoBanner(
              displayName = primary.displayName,
              photoUri = primary.photoUri,
              modifier = Modifier
                .fillMaxWidth()
                .height(bannerHeight),
              shape = RoundedCornerShape(24.dp),
            )
          } else {
            ContactAvatar(
              displayName = primary.displayName,
              photoUri = primary.photoUri,
              size = if (showKeypad) 64.dp else 104.dp,
            )
          }

        Text(
          text = primary.displayName,
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )

        if (primary.phoneNumber != primary.displayName) {
          Text(
            text = primary.phoneNumber,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          BabofonBrandLogo(size = 18.dp)
          val statusLabel = when (primary.status) {
            CallStatus.RINGING -> stringResource(R.string.call_status_incoming)
            CallStatus.DIALING, CallStatus.CONNECTING -> stringResource(R.string.call_status_dialing)
            CallStatus.ACTIVE -> CallDurationFormatter.formatSeconds(elapsedSeconds)
            CallStatus.HOLDING -> stringResource(R.string.call_status_holding)
            CallStatus.SELECT_PHONE_ACCOUNT -> stringResource(R.string.call_status_select_sim)
            CallStatus.DISCONNECTING -> stringResource(R.string.call_status_disconnecting)
            CallStatus.DISCONNECTED -> stringResource(R.string.call_status_disconnected)
          }
          Text(
            text = statusLabel,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
          )
          if (primary.simSlot != null) {
            SimBadge(simSlot = primary.simSlot)
          }
        }
      }

      when {
        primary.status == CallStatus.SELECT_PHONE_ACCOUNT -> {
          val context = LocalContext.current
          val telecom = remember { context.getSystemService(TelecomManager::class.java) }
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            primary.availableAccounts.forEachIndexed { idx, handle ->
              val label = runCatching { telecom?.getPhoneAccount(handle)?.label?.toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: stringResource(R.string.sim_slot_n, idx + 1)
              Button(
                onClick = { onSelectPhoneAccount(primary.callId, handle) },
                modifier = Modifier
                  .fillMaxWidth()
                  .height(52.dp),
              ) {
                Text(label)
              }
            }
            Spacer(Modifier.height(4.dp))
            Button(
              onClick = onHangup,
              shape = CircleShape,
              colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
              modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .height(56.dp)
                .width(112.dp),
            ) {
              Icon(
                painter = painterResource(R.drawable.ic_call_end),
                contentDescription = stringResource(R.string.call_action_hangup),
                modifier = Modifier.size(24.dp),
              )
            }
          }
        }

        primary.status == CallStatus.RINGING -> {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            IncomingActionButton(
              onClick = onDecline,
              iconRes = R.drawable.ic_call_end,
              label = stringResource(R.string.call_action_decline),
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
              buttonSize = 68.dp,
              iconSize = 28.dp,
            )
            IncomingActionButton(
              onClick = onIgnore,
              iconRes = R.drawable.ic_notifications_off,
              label = stringResource(R.string.call_action_ignore),
              containerColor = MaterialTheme.colorScheme.surfaceVariant,
              contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
              buttonSize = 60.dp,
              iconSize = 24.dp,
            )
            IncomingActionButton(
              onClick = onAnswer,
              iconRes = R.drawable.ic_call,
              label = stringResource(R.string.call_action_answer),
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
              buttonSize = 68.dp,
              iconSize = 28.dp,
            )
          }
        }

        else -> {
          Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            if (showKeypad) {
              if (dtmfPreview.isNotEmpty()) {
                Text(
                  text = dtmfPreview,
                  style = MaterialTheme.typography.titleLarge,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              DtmfKeypad(
                onDigitClick = { digit ->
                  dtmfPreview += digit
                  dtmfJob?.cancel()
                  val currentSeq = dtmfSeq + 1
                  dtmfSeq = currentSeq
                  onStopDtmf()
                  dtmfJob = scope.launch {
                    onDtmfDigit(digit)
                    try {
                      delay(120L)
                    } finally {
                      withContext(NonCancellable) {
                        if (dtmfSeq == currentSeq) {
                          onStopDtmf()
                        }
                      }
                    }
                  }
                },
              )
            } else {
              CallControlsGrid(
                audio = uiState.audio,
                isHolding = primary.status == CallStatus.HOLDING,
                canHold = primary.canHold,
                showMerge = secondary != null && (primary.canMerge || secondary.canMerge),
                onToggleMute = onToggleMute,
                onToggleKeypad = { showKeypad = true },
                onToggleSpeaker = onToggleSpeaker,
                onBluetoothClick = {
                  if (uiState.audio.bluetoothDevices.size > 1) {
                    showBtDialog = true
                  } else {
                    onRouteBluetooth(null)
                  }
                },
                onToggleHold = onToggleHold,
                onMerge = onMergeCalls,
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              if (showKeypad) {
                OutlinedButton(
                  onClick = { showKeypad = false },
                  modifier = Modifier.padding(end = 16.dp),
                ) {
                  Text(stringResource(R.string.action_back))
                }
              }

              Button(
                onClick = onHangup,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                  .height(64.dp)
                  .width(120.dp),
              ) {
                Icon(
                  painter = painterResource(R.drawable.ic_call_end),
                  contentDescription = stringResource(R.string.call_action_hangup),
                  modifier = Modifier.size(28.dp),
                )
              }
            }
          }
        }
      }
    }
    }
  }

  if (showBtDialog) {
    AlertDialog(
      onDismissRequest = { showBtDialog = false },
      title = { Text(stringResource(R.string.call_action_bluetooth)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          val isPhoneActive = !uiState.audio.isBluetoothOn
          OutlinedButton(
            onClick = {
              showBtDialog = false
              onRoutePhone()
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(stringResource(R.string.call_bluetooth_phone))
              if (isPhoneActive) {
                Icon(
                  painter = painterResource(R.drawable.ic_check),
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
          uiState.audio.bluetoothDevices.forEach { bt ->
            val isBtActive = uiState.audio.isBluetoothOn && uiState.audio.activeBluetoothAddress == bt.address
            OutlinedButton(
              onClick = {
                showBtDialog = false
                onRouteBluetooth(bt)
              },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(bt.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (isBtActive) {
                  Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showBtDialog = false }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }
}

@Composable
private fun SecondaryCallCard(
  secondary: ActiveCallUi,
  canMerge: Boolean,
  onSwap: () -> Unit,
  onMerge: () -> Unit,
  onHangup: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = secondary.displayName,
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val statusRes = when (secondary.status) {
          CallStatus.HOLDING -> R.string.call_status_holding
          CallStatus.RINGING -> R.string.call_status_incoming
          CallStatus.DIALING, CallStatus.CONNECTING -> R.string.call_status_dialing
          CallStatus.DISCONNECTING -> R.string.call_status_disconnecting
          CallStatus.DISCONNECTED -> R.string.call_status_disconnected
          else -> R.string.call_status_active
        }
        Text(
          text = stringResource(statusRes),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilledTonalIconButton(onClick = onSwap) {
          Icon(
            painter = painterResource(R.drawable.ic_swap_calls),
            contentDescription = stringResource(R.string.call_action_swap),
          )
        }
        if (canMerge) {
          FilledTonalIconButton(onClick = onMerge) {
            Icon(
              painter = painterResource(R.drawable.ic_call_merge),
              contentDescription = stringResource(R.string.call_action_merge),
            )
          }
        }
        FilledTonalIconButton(
          onClick = onHangup,
          colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
          ),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_call_end),
            contentDescription = stringResource(R.string.call_action_hangup),
          )
        }
      }
    }
  }
}

@Composable
private fun CallControlsGrid(
  audio: CallAudioUi,
  isHolding: Boolean,
  canHold: Boolean,
  showMerge: Boolean,
  onToggleMute: () -> Unit,
  onToggleKeypad: () -> Unit,
  onToggleSpeaker: () -> Unit,
  onBluetoothClick: () -> Unit,
  onToggleHold: () -> Unit,
  onMerge: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
      ControlTile(
        iconRes = R.drawable.ic_mic_off,
        label = stringResource(R.string.call_action_mute),
        active = audio.isMuted,
        onClick = onToggleMute,
      )
      ControlTile(
        iconRes = R.drawable.ic_dialpad,
        label = stringResource(R.string.call_action_keypad),
        active = false,
        onClick = onToggleKeypad,
      )
      ControlTile(
        iconRes = R.drawable.ic_volume_up,
        label = stringResource(R.string.call_action_speaker),
        active = audio.isSpeakerOn,
        onClick = onToggleSpeaker,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
      ControlTile(
        iconRes = R.drawable.ic_bluetooth_audio,
        label = stringResource(R.string.call_action_bluetooth),
        active = audio.isBluetoothOn,
        enabled = audio.supportsBluetooth,
        onClick = onBluetoothClick,
      )
      ControlTile(
        iconRes = if (isHolding) R.drawable.ic_play_arrow else R.drawable.ic_pause,
        label = stringResource(if (isHolding) R.string.call_action_unhold else R.string.call_action_hold),
        active = isHolding,
        enabled = canHold,
        onClick = onToggleHold,
      )
      if (showMerge) {
        ControlTile(
          iconRes = R.drawable.ic_call_merge,
          label = stringResource(R.string.call_action_merge),
          active = false,
          onClick = onMerge,
        )
      }
    }
  }
}

@Composable
private fun ControlTile(
  @DrawableRes iconRes: Int,
  label: String,
  active: Boolean,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(6.dp),
    modifier = Modifier.width(84.dp),
  ) {
    FilledTonalIconButton(
      onClick = onClick,
      enabled = enabled,
      colors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
      ),
      modifier = Modifier.size(60.dp),
    ) {
      Icon(painter = painterResource(iconRes), contentDescription = label, modifier = Modifier.size(26.dp))
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun IncomingActionButton(
  onClick: () -> Unit,
  @DrawableRes iconRes: Int,
  label: String,
  containerColor: androidx.compose.ui.graphics.Color,
  contentColor: androidx.compose.ui.graphics.Color,
  buttonSize: Dp,
  iconSize: Dp,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier
      .clip(RoundedCornerShape(18.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 4.dp),
  ) {
    Surface(
      shape = CircleShape,
      color = containerColor,
      contentColor = contentColor,
      modifier = Modifier.size(buttonSize),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painter = painterResource(iconRes),
          contentDescription = label,
          modifier = Modifier.size(iconSize),
        )
      }
    }
    Spacer(Modifier.height(8.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      maxLines = 1,
      softWrap = false,
    )
  }
}

private val DtmfRows = listOf(
  listOf('1', '2', '3'),
  listOf('4', '5', '6'),
  listOf('7', '8', '9'),
  listOf('*', '0', '#'),
)

@Composable
private fun DtmfKeypad(onDigitClick: (Char) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    DtmfRows.forEach { row ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        row.forEach { ch ->
          Surface(
            onClick = { onDigitClick(ch) },
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
              .weight(1f)
              .height(52.dp),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Text(text = ch.toString(), style = MaterialTheme.typography.titleLarge)
            }
          }
        }
      }
    }
  }
}
