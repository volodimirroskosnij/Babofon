package com.babofon.app.feature.phone

import android.media.ToneGenerator
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.babofon.app.R
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.model.ContactRowUi
import com.babofon.app.core.telecom.SimSlotInfo

private val DialpadKeys = listOf(
  listOf("1" to "", "2" to "ABC АБВГ", "3" to "DEF ДЕЄЖ"),
  listOf("4" to "GHI ЗИІЇ", "5" to "JKL ЙКЛМ", "6" to "MNO НОПР"),
  listOf("7" to "PQRS СТУФ", "8" to "TUV ХЦЧШ", "9" to "WXYZ ЩЬЮЯ"),
  listOf("*" to "", "0" to "+", "#" to ""),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DialpadSheetContent(
  rawNumber: String,
  formattedNumber: String,
  matches: List<ContactRowUi>,
  activeSims: List<SimSlotInfo>,
  onDigit: (String) -> Unit,
  onBackspace: () -> Unit,
  onClear: () -> Unit,
  onSelectMatch: (ContactRowUi) -> Unit,
  onCallWithSim: (Int?) -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 20.dp)
      .padding(bottom = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    if (rawNumber.isNotEmpty() && matches.isNotEmpty()) {
      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 150.dp)
          .padding(bottom = 8.dp),
      ) {
        items(matches, key = { it.id }) { contact ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onSelectMatch(contact) }
              .padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            ContactAvatar(displayName = contact.displayName, photoUri = contact.photoUri, size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = contact.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = contact.phoneNumber,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Icon(
              painter = painterResource(R.drawable.ic_call),
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Spacer(Modifier.size(44.dp))
      Text(
        text = formattedNumber.ifEmpty { stringResource(R.string.dialpad_preview_hint) },
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        color = if (rawNumber.isEmpty()) {
          MaterialTheme.colorScheme.onSurfaceVariant
        } else {
          MaterialTheme.colorScheme.onSurface
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
          .weight(1f)
          .padding(horizontal = 8.dp),
      )
      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(CircleShape)
          .combinedClickable(
            enabled = rawNumber.isNotEmpty(),
            role = Role.Button,
            onClick = onBackspace,
            onLongClick = onClear,
          ),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_backspace),
          contentDescription = stringResource(R.string.action_backspace),
          tint = if (rawNumber.isNotEmpty()) {
            MaterialTheme.colorScheme.onSurface
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
          },
        )
      }
    }

    Spacer(Modifier.height(6.dp))

    DialpadKeys.forEach { row ->
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        row.forEach { (digit, sub) ->
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier
              .weight(1f)
              .height(58.dp)
              .clip(RoundedCornerShape(24.dp))
              .combinedClickable(
                onClick = { onDigit(digit) },
                onLongClick = if (digit == "0") {
                  { onDigit("+") }
                } else {
                  null
                },
              ),
          ) {
            Column(
              modifier = Modifier.fillMaxSize(),
              verticalArrangement = Arrangement.Center,
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              Text(
                text = digit,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
              )
              if (sub.isNotEmpty()) {
                Text(
                  text = sub,
                  style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  softWrap = false,
                )
              }
            }
          }
        }
      }
    }

    Spacer(Modifier.height(12.dp))
    if (activeSims.size >= 2) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        activeSims.take(2).forEachIndexed { index, sim ->
          if (index == 0) {
            Button(
              onClick = { onCallWithSim(sim.slotNumber) },
              enabled = rawNumber.isNotBlank(),
              modifier = Modifier
                .weight(1f)
                .height(52.dp),
            ) {
              Icon(
                painter = painterResource(R.drawable.ic_call),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(sim.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          } else {
            OutlinedButton(
              onClick = { onCallWithSim(sim.slotNumber) },
              enabled = rawNumber.isNotBlank(),
              modifier = Modifier
                .weight(1f)
                .height(52.dp),
            ) {
              Icon(
                painter = painterResource(R.drawable.ic_call),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(sim.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    } else {
      Button(
        onClick = { onCallWithSim(null) },
        enabled = rawNumber.isNotBlank(),
        modifier = Modifier
          .fillMaxWidth()
          .height(52.dp),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_call),
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.action_call))
      }
    }
  }
}

internal fun playKeyTone(toneGenerator: ToneGenerator?, digit: String) {
  val tone = when (digit) {
    "0" -> ToneGenerator.TONE_DTMF_0
    "1" -> ToneGenerator.TONE_DTMF_1
    "2" -> ToneGenerator.TONE_DTMF_2
    "3" -> ToneGenerator.TONE_DTMF_3
    "4" -> ToneGenerator.TONE_DTMF_4
    "5" -> ToneGenerator.TONE_DTMF_5
    "6" -> ToneGenerator.TONE_DTMF_6
    "7" -> ToneGenerator.TONE_DTMF_7
    "8" -> ToneGenerator.TONE_DTMF_8
    "9" -> ToneGenerator.TONE_DTMF_9
    "*" -> ToneGenerator.TONE_DTMF_S
    "#" -> ToneGenerator.TONE_DTMF_P
    else -> return
  }
  runCatching { toneGenerator?.startTone(tone, 90) }
}
