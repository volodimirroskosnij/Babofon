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
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.datastore.UserSettings
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.EnlargedContactPhotoBanner
import com.babofon.app.core.designsystem.SimBadge
import com.babofon.app.core.model.ThemeMode
import com.babofon.app.data.editor.ScreenLayoutRepository
import com.babofon.app.data.updates.GitHubUpdateRepository
import com.babofon.app.ui.editor.IncomingCallLayoutConfig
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
  @Inject lateinit var screenLayoutRepository: ScreenLayoutRepository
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
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )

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
      val incomingCallLayout by screenLayoutRepository.incomingCallLayoutState.collectAsStateWithLifecycle()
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
          incomingCallLayout = incomingCallLayout,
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
  incomingCallLayout: IncomingCallLayoutConfig?,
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
  var dtmfSeq by remember { mutableIntStateOf(0) }
  var showBtDialog by rememberSaveable { mutableStateOf(false) }
  var elapsedSeconds by remember { mutableLongStateOf(0L) }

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
      val showEnlargedBanner = enlargedContactPhoto &&
        !showKeypad &&
        !primary.photoUri.isNullOrBlank() &&
        maxHeight >= 480.dp
      val bannerHeight = when {
        secondary != null -> (maxHeight * 0.28f).coerceIn(130.dp, 240.dp)
        primary.status == CallStatus.RINGING -> (maxHeight * 0.42f).coerceIn(150.dp, 380.dp)
        else -> (maxHeight * 0.38f).coerceIn(150.dp, 320.dp)
      }

      if (primary.status == CallStatus.RINGING) {
        Box(modifier = Modifier.fillMaxSize()) {
          CallerHeaderSection(
            primary = primary,
            secondary = secondary,
            statusLabel = stringResource(R.string.call_status_incoming),
            showEnlargedBanner = showEnlargedBanner,
            bannerHeight = bannerHeight,
            avatarSize = 104.dp,
            onSwapCalls = onSwapCalls,
            onMergeCalls = onMergeCalls,
            onHangupSecondary = onHangupSecondary,
            modifier = Modifier
              .fillMaxWidth()
              .padding(
                start = if (showEnlargedBanner) 16.dp else 24.dp,
                end = if (showEnlargedBanner) 16.dp else 24.dp,
                top = if (showEnlargedBanner) 16.dp else 44.dp,
              ),
          )

          if (incomingCallLayout != null) {
            IncomingCallButtonsOverlay(
              layout = incomingCallLayout,
              editable = false,
              onAnswer = onAnswer,
              onIgnore = onIgnore,
              onDecline = onDecline,
            )
          }
        }
      } else {
        val statusLabel = when (primary.status) {
          CallStatus.DIALING, CallStatus.CONNECTING -> stringResource(R.string.call_status_dialing)
          CallStatus.ACTIVE -> CallDurationFormatter.formatSeconds(elapsedSeconds)
          CallStatus.HOLDING -> stringResource(R.string.call_status_holding)
          CallStatus.SELECT_PHONE_ACCOUNT -> stringResource(R.string.call_status_select_sim)
          CallStatus.DISCONNECTING -> stringResource(R.string.call_status_disconnecting)
          CallStatus.DISCONNECTED -> stringResource(R.string.call_status_disconnected)
          CallStatus.RINGING -> stringResource(R.string.call_status_incoming)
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
          CallerHeaderSection(
            primary = primary,
            secondary = secondary,
            statusLabel = statusLabel,
            showEnlargedBanner = showEnlargedBanner,
            bannerHeight = bannerHeight,
            avatarSize = if (showKeypad) 64.dp else 104.dp,
            onSwapCalls = onSwapCalls,
            onMergeCalls = onMergeCalls,
            onHangupSecondary = onHangupSecondary,
          )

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
                  colors = ButtonDefaults.buttonColors(
                    containerColor = CallActionColors.HangupRed,
                    contentColor = CallActionColors.HangupContentWhite,
                  ),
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
                    colors = ButtonDefaults.buttonColors(
                      containerColor = CallActionColors.HangupRed,
                      contentColor = CallActionColors.HangupContentWhite,
                    ),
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
  }

  if (showBtDialog) {
    BluetoothRouteDialog(
      audio = uiState.audio,
      onRoutePhone = onRoutePhone,
      onRouteBluetooth = onRouteBluetooth,
      onDismiss = { showBtDialog = false },
    )
  }
}

@Composable
private fun CallerHeaderSection(
  primary: ActiveCallUi,
  secondary: ActiveCallUi?,
  statusLabel: String,
  showEnlargedBanner: Boolean,
  bannerHeight: Dp,
  avatarSize: Dp,
  onSwapCalls: () -> Unit,
  onMergeCalls: () -> Unit,
  onHangupSecondary: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier,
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
        size = avatarSize,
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
}
