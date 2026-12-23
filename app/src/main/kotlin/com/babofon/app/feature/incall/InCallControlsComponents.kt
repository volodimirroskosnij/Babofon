package com.babofon.app.feature.incall

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.babofon.app.R

@Composable
internal fun BluetoothRouteDialog(
  audio: CallAudioUi,
  onRoutePhone: () -> Unit,
  onRouteBluetooth: (BluetoothDeviceUi) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.call_action_bluetooth)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val isPhoneActive = !audio.isBluetoothOn
        OutlinedButton(
          onClick = {
            onDismiss()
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
        audio.bluetoothDevices.forEach { bt ->
          val isBtActive = audio.isBluetoothOn && audio.activeBluetoothAddress == bt.address
          OutlinedButton(
            onClick = {
              onDismiss()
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
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.contact_cancel))
      }
    },
  )
}

@Composable
internal fun SecondaryCallCard(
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
internal fun CallControlsGrid(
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

private val DtmfRows = listOf(
  listOf('1', '2', '3'),
  listOf('4', '5', '6'),
  listOf('7', '8', '9'),
  listOf('*', '0', '#'),
)

@Composable
internal fun DtmfKeypad(onDigitClick: (Char) -> Unit) {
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
