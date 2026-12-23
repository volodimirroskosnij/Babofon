package com.babofon.app.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.babofon.app.R
import com.babofon.app.core.telecom.SimSlotInfo
import com.babofon.app.ui.theme.BabofonBrandLogo

@Composable
fun SimPickerDialog(
  sims: List<SimSlotInfo>,
  onSelect: (SimSlotInfo) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.call_choose_sim_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        sims.forEach { sim ->
          OutlinedButton(
            onClick = { onSelect(sim) },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.fillMaxWidth()) {
              val defaultLabel = stringResource(R.string.sim_slot_n, sim.slotNumber)
              val title = if (sim.displayName.isBlank() || sim.displayName.equals(defaultLabel, ignoreCase = true)) {
                defaultLabel
              } else {
                "$defaultLabel: ${sim.displayName}"
              }
              Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
              )
              if (sim.carrierName.isNotBlank() && sim.carrierName != sim.displayName) {
                Text(
                  text = sim.carrierName,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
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
fun SmsComposeWarningDialog(
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    icon = {
      Icon(
        painter = painterResource(R.drawable.ic_warning),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.size(28.dp),
      )
    },
    title = { Text(stringResource(R.string.sms_warning_title)) },
    text = { Text(stringResource(R.string.sms_warning_message)) },
    confirmButton = {
      TextButton(onClick = onConfirm) {
        Text(stringResource(R.string.sms_warning_continue))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.contact_cancel))
      }
    },
  )
}

@Composable
fun ScrollableChangelogCard(
  changelogText: String,
  modifier: Modifier = Modifier,
) {
  val lines = changelogText.lines()
    .map { it.trim() }
    .filter { it.isNotEmpty() }

  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    modifier = modifier
      .fillMaxWidth()
      .heightIn(max = 280.dp),
  ) {
    Column(
      modifier = Modifier
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      lines.forEach { line ->
        Text(
          text = line,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
    }
  }
}

@Composable
fun WhatsNewDialog(
  title: String,
  summary: String,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        BabofonBrandLogo(size = 28.dp)
        Text(
          text = title,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.SemiBold,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScrollableChangelogCard(changelogText = summary)
      }
    },
    confirmButton = {
      Button(onClick = onDismiss) {
        Text(stringResource(R.string.whats_new_ok))
      }
    },
  )
}
