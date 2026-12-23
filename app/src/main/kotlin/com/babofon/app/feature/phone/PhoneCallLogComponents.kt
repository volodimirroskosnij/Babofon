package com.babofon.app.feature.phone

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.babofon.app.R
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.QuickActionButtons
import com.babofon.app.core.designsystem.SimBadge
import com.babofon.app.core.model.CallDirection
import com.babofon.app.data.calllog.CallLogItemUi
import com.babofon.app.feature.incall.CallDurationFormatter
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun CallLogRow(
  entry: CallLogItemUi,
  isSelected: Boolean,
  isSelectionMode: Boolean,
  isBlocked: Boolean,
  onRowClick: () -> Unit,
  onRowLongClick: () -> Unit,
  onCallClick: () -> Unit,
  onSmsClick: () -> Unit,
  onToggleBlock: (Boolean) -> Unit,
  onOpenOrSaveContact: () -> Unit,
  onCopy: () -> Unit,
  onDelete: () -> Unit,
) {
  var showRowMenu by remember { mutableStateOf(false) }

  val rowBackground = if (isSelected) {
    Modifier.background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f))
  } else {
    Modifier
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .then(rowBackground)
      .combinedClickable(
        onClick = onRowClick,
        onLongClick = onRowLongClick,
      )
      .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(contentAlignment = Alignment.Center) {
      ContactAvatar(
        displayName = entry.displayName,
        photoUri = entry.photoUri,
        size = 44.dp,
      )
      if (isSelected) {
        Icon(
          painter = painterResource(R.drawable.ic_check_circle),
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(26.dp),
        )
      }
    }
    Spacer(Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = entry.displayName,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Medium,
        color = if (entry.direction == CallDirection.MISSED) {
          MaterialTheme.colorScheme.error
        } else {
          MaterialTheme.colorScheme.onSurface
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        val (iconRes, tint) = when (entry.direction) {
          CallDirection.INCOMING -> R.drawable.ic_call_received to MaterialTheme.colorScheme.primary
          CallDirection.OUTGOING -> R.drawable.ic_call_made to MaterialTheme.colorScheme.onSurfaceVariant
          CallDirection.MISSED -> R.drawable.ic_call_missed to MaterialTheme.colorScheme.error
          CallDirection.BLOCKED -> R.drawable.ic_block to MaterialTheme.colorScheme.error
          CallDirection.IGNORED -> R.drawable.ic_notifications_off to MaterialTheme.colorScheme.onSurfaceVariant
        }
        Row(
          modifier = Modifier
            .align(Alignment.CenterVertically)
            .padding(vertical = 1.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(15.dp),
          )
          Text(
            text = entry.timestampLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (entry.direction == CallDirection.IGNORED) {
          Text(
            text = "• ${stringResource(R.string.call_status_ignored)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
              .align(Alignment.CenterVertically)
              .padding(vertical = 1.dp),
          )
        }
        if (entry.durationSeconds > 0L) {
          Text(
            text = "• ${CallDurationFormatter.formatSeconds(entry.durationSeconds)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
              .align(Alignment.CenterVertically)
              .padding(vertical = 1.dp),
          )
        }
        if (entry.simSlot != null) {
          SimBadge(
            simSlot = entry.simSlot,
            modifier = Modifier
              .align(Alignment.CenterVertically)
              .padding(vertical = 1.dp),
          )
        }
      }
    }
    if (!isSelectionMode) {
      QuickActionButtons(
        onCallClick = onCallClick,
        onSmsClick = onSmsClick,
        enabled = entry.isDialable,
      )
      Box {
        IconButton(onClick = { showRowMenu = true }) {
          Icon(
            painter = painterResource(R.drawable.ic_more_vert),
            contentDescription = stringResource(R.string.more_options),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        DropdownMenu(
          expanded = showRowMenu,
          onDismissRequest = { showRowMenu = false },
        ) {
          if (entry.isDialable) {
            DropdownMenuItem(
              text = {
                Text(
                  stringResource(
                    if (isBlocked) R.string.blocklist_unblock else R.string.blocklist_block,
                  ),
                )
              },
              onClick = {
                showRowMenu = false
                onToggleBlock(isBlocked)
              },
            )
            DropdownMenuItem(
              text = {
                Text(
                  stringResource(
                    if (entry.contactId != null) R.string.call_detail_open_contact else R.string.call_detail_save_contact,
                  ),
                )
              },
              onClick = {
                showRowMenu = false
                onOpenOrSaveContact()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.call_detail_copy)) },
              onClick = {
                showRowMenu = false
                onCopy()
              },
            )
          }
          DropdownMenuItem(
            text = { Text(stringResource(R.string.call_detail_delete), color = MaterialTheme.colorScheme.error) },
            onClick = {
              showRowMenu = false
              onDelete()
            },
          )
        }
      }
    }
  }
}

@Composable
internal fun CallDetailSheetContent(
  entry: CallLogItemUi,
  isBlocked: Boolean,
  onCall: () -> Unit,
  onSms: () -> Unit,
  onOpenOrSaveContact: () -> Unit,
  onToggleBlock: () -> Unit,
  onCopy: () -> Unit,
  onDelete: () -> Unit,
) {
  val fullDate = remember(entry.timestampMillis) {
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.timestampMillis))
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 20.dp)
      .padding(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      ContactAvatar(displayName = entry.displayName, photoUri = entry.photoUri, size = 52.dp)
      Column(modifier = Modifier.weight(1f)) {
        Text(text = entry.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        if (entry.displayName != entry.formattedNumber) {
          Text(
            text = entry.formattedNumber,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      if (entry.simSlot != null) {
        SimBadge(simSlot = entry.simSlot)
      }
    }

    val statusExtra = if (entry.direction == CallDirection.IGNORED) {
      "  •  ${stringResource(R.string.call_status_ignored)}"
    } else {
      ""
    }
    Text(
      text = "$fullDate  •  ${stringResource(R.string.call_detail_duration)}: ${CallDurationFormatter.formatSeconds(entry.durationSeconds)}$statusExtra",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (entry.isDialable) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Button(onClick = onCall, modifier = Modifier.weight(1f)) {
          Icon(
            painter = painterResource(R.drawable.ic_call),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.action_call))
        }
        OutlinedButton(onClick = onSms, modifier = Modifier.weight(1f)) {
          Icon(
            painter = painterResource(R.drawable.ic_chat_bubble_outline),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.action_sms))
        }
      }
    }

    if (entry.contactId != null || entry.isDialable) {
      CallSheetActionRow(
        iconRes = if (entry.contactId != null) R.drawable.ic_person else R.drawable.ic_person_add,
        label = stringResource(
          if (entry.contactId != null) R.string.call_detail_open_contact else R.string.call_detail_save_contact,
        ),
        onClick = onOpenOrSaveContact,
      )
    }

    if (entry.isDialable) {
      CallSheetActionRow(
        iconRes = R.drawable.ic_block,
        label = stringResource(
          if (isBlocked) R.string.blocklist_unblock else R.string.blocklist_block,
        ),
        onClick = onToggleBlock,
      )
      CallSheetActionRow(
        iconRes = R.drawable.ic_content_copy,
        label = stringResource(R.string.call_detail_copy),
        onClick = onCopy,
      )
    }

    CallSheetActionRow(
      iconRes = R.drawable.ic_delete,
      label = stringResource(R.string.call_detail_delete),
      tint = MaterialTheme.colorScheme.error,
      onClick = onDelete,
    )
  }
}

@Composable
private fun CallSheetActionRow(
  @DrawableRes iconRes: Int,
  label: String,
  tint: Color = MaterialTheme.colorScheme.primary,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Icon(
      painter = painterResource(iconRes),
      contentDescription = null,
      tint = tint,
      modifier = Modifier.size(20.dp),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.bodyLarge,
      color = tint,
      fontWeight = FontWeight.Medium,
    )
  }
}
