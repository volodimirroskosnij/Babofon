package com.babofon.app.feature.phone

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import com.babofon.app.R
import com.babofon.app.core.designsystem.BabofonSearchTopBar
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.FavoritesStrip
import com.babofon.app.core.designsystem.LongSetSaver
import com.babofon.app.core.designsystem.QuickActionButtons
import com.babofon.app.core.designsystem.SimBadge
import com.babofon.app.core.designsystem.pagedRefreshStateItems
import com.babofon.app.core.model.CallDirection
import com.babofon.app.core.model.ContactRowUi
import com.babofon.app.core.telecom.SimSlotInfo
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.calllog.CallLogFilter
import com.babofon.app.data.calllog.CallLogItemUi
import com.babofon.app.feature.incall.CallDurationFormatter
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PhoneScreen(
  onSettingsClick: () -> Unit,
  onDialNumber: (String, Int?) -> Unit,
  onOpenSms: (String) -> Unit,
  onOpenContact: (Long) -> Unit,
  onSaveContact: (String) -> Unit,
  onShowMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
  prefilledDialNumber: String? = null,
  onPrefilledConsumed: () -> Unit = {},
  viewModel: PhoneViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val blockedKeys by viewModel.blockedKeys.collectAsStateWithLifecycle()
  val lazyCalls = viewModel.pagedCalls.collectAsLazyPagingItems()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val clipboard = LocalClipboardManager.current

  var showDialpad by rememberSaveable { mutableStateOf(false) }
  var selectedCallDetail by remember { mutableStateOf<CallLogItemUi?>(null) }
  var selectedCallIds by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
  var showSelectionMenu by remember { mutableStateOf(false) }
  var pendingDeleteCallIds by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
  val isSelectionMode = selectedCallIds.isNotEmpty()

  BackHandler(enabled = isSelectionMode) {
    selectedCallIds = emptySet()
  }

  LaunchedEffect(uiState.filter, viewModel.searchQuery) {
    selectedCallIds = emptySet()
  }

  val handleBlockNumbers: (List<String>) -> Unit = { numbers ->
    viewModel.blockNumbers(numbers) { result ->
      when (result) {
        is BlockActionResult.Success -> {
          val msg = when {
            numbers.size == 1 && result.count > 0 ->
              context.getString(R.string.blocklist_blocked_msg, numbers.first())
            result.count > 0 ->
              context.getString(R.string.blocklist_blocked_count, result.count)
            else ->
              context.getString(R.string.blocklist_none_added)
          }
          onShowMessage(msg)
        }
        BlockActionResult.EmergencyBlocked ->
          onShowMessage(context.getString(R.string.blocklist_emergency_error))
        BlockActionResult.RoleRequired ->
          onShowMessage(context.getString(R.string.blocklist_role_needed))
        is BlockActionResult.Error ->
          onShowMessage(result.message)
      }
    }
  }

  LaunchedEffect(prefilledDialNumber) {
    if (prefilledDialNumber != null) {
      if (prefilledDialNumber.isNotEmpty()) {
        viewModel.setDialpadNumber(prefilledDialNumber)
      }
      showDialpad = true
      onPrefilledConsumed()
    }
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshSims()
        viewModel.markMissedCallsAsRead()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  Column(modifier = modifier.fillMaxSize()) {
    if (isSelectionMode) {
      TopAppBar(
        windowInsets = WindowInsets(0),
        title = {
          Text(
            pluralStringResource(R.plurals.selection_count, selectedCallIds.size, selectedCallIds.size),
          )
        },
        navigationIcon = {
          IconButton(onClick = { selectedCallIds = emptySet() }) {
            Icon(
              painter = painterResource(R.drawable.ic_close),
              contentDescription = stringResource(R.string.action_clear),
            )
          }
        },
        actions = {
          val selectAllCalls = {
            val allIds = buildSet(lazyCalls.itemCount) {
              for (i in 0 until lazyCalls.itemCount) {
                lazyCalls.peek(i)?.id?.let(::add)
              }
            }
            if (allIds.isNotEmpty()) selectedCallIds = allIds
          }
          IconButton(onClick = selectAllCalls) {
            Icon(
              painter = painterResource(R.drawable.ic_check),
              contentDescription = stringResource(R.string.action_select_all),
            )
          }
          Box {
            IconButton(onClick = { showSelectionMenu = true }) {
              Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.more_options),
              )
            }
            DropdownMenu(
              expanded = showSelectionMenu,
              onDismissRequest = { showSelectionMenu = false },
            ) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.action_select_all)) },
                onClick = {
                  showSelectionMenu = false
                  selectAllCalls()
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.blocklist_block_selected)) },
                onClick = {
                  showSelectionMenu = false
                  val numbers = (0 until lazyCalls.itemCount)
                    .mapNotNull { lazyCalls.peek(it) }
                    .filter { it.id in selectedCallIds && it.isDialable }
                    .map { it.rawNumber }
                  selectedCallIds = emptySet()
                  if (numbers.isNotEmpty()) handleBlockNumbers(numbers)
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_selected), color = MaterialTheme.colorScheme.error) },
                onClick = {
                  showSelectionMenu = false
                  pendingDeleteCallIds = selectedCallIds
                },
              )
            }
          }
        },
      )
    } else {
      BabofonSearchTopBar(
        query = viewModel.searchQuery,
        onQueryChange = viewModel::onSearchQueryChange,
        placeholder = stringResource(R.string.search_phone_hint),
        onSettingsClick = onSettingsClick,
      )
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
      ) {
      if (!isSelectionMode && viewModel.searchQuery.isBlank() && uiState.favorites.isNotEmpty()) {
        item(key = "favorites", contentType = "favorites") {
          FavoritesStrip(
            favorites = uiState.favorites,
            onFavoriteCall = { fav -> onDialNumber(fav.phoneNumber, null) },
          )
        }
      }

      item(key = "filters", contentType = "filters") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = uiState.filter == CallLogFilter.ALL,
            onClick = { viewModel.onFilterSelected(CallLogFilter.ALL) },
            label = { Text(stringResource(R.string.filter_all)) },
          )
          FilterChip(
            selected = uiState.filter == CallLogFilter.MISSED,
            onClick = { viewModel.onFilterSelected(CallLogFilter.MISSED) },
            label = { Text(stringResource(R.string.filter_missed)) },
          )
          FilterChip(
            selected = uiState.filter == CallLogFilter.INCOMING,
            onClick = { viewModel.onFilterSelected(CallLogFilter.INCOMING) },
            label = { Text(stringResource(R.string.filter_incoming)) },
          )
          FilterChip(
            selected = uiState.filter == CallLogFilter.OUTGOING,
            onClick = { viewModel.onFilterSelected(CallLogFilter.OUTGOING) },
            label = { Text(stringResource(R.string.filter_outgoing)) },
          )
        }
      }

      pagedRefreshStateItems(
        loadState = lazyCalls.loadState.refresh,
        itemCount = lazyCalls.itemCount,
        emptyTextRes = R.string.call_log_empty,
        keyPrefix = "call_log",
      )

      items(
        count = lazyCalls.itemCount,
        key = lazyCalls.itemKey { it.id },
        contentType = lazyCalls.itemContentType { "call_row" },
      ) { index ->
        val entry = lazyCalls[index] ?: return@items
        val isSelected = entry.id in selectedCallIds
        val rowBlocked = viewModel.isEntryBlocked(blockedKeys, entry)
        CallLogRow(
          entry = entry,
          isSelected = isSelected,
          isSelectionMode = isSelectionMode,
          isBlocked = rowBlocked,
          onRowClick = {
            if (isSelectionMode) {
              selectedCallIds = if (isSelected) selectedCallIds - entry.id else selectedCallIds + entry.id
            } else {
              selectedCallDetail = entry
            }
          },
          onRowLongClick = {
            selectedCallIds = if (isSelected) selectedCallIds - entry.id else selectedCallIds + entry.id
          },
          onCallClick = {
            if (entry.isDialable) onDialNumber(entry.rawNumber, null)
          },
          onSmsClick = {
            if (entry.isDialable) onOpenSms(entry.rawNumber)
          },
          onToggleBlock = { currentlyBlocked ->
            if (currentlyBlocked) {
              viewModel.unblockNumber(entry.rawNumber) { ok ->
                val msg = if (ok) {
                  context.getString(R.string.blocklist_unblocked_msg, entry.formattedNumber)
                } else {
                  context.getString(R.string.blocklist_role_needed)
                }
                onShowMessage(msg)
              }
            } else {
              handleBlockNumbers(listOf(entry.rawNumber))
            }
          },
          onOpenOrSaveContact = {
            if (entry.contactId != null) onOpenContact(entry.contactId)
            else if (entry.isDialable) onSaveContact(entry.rawNumber)
          },
          onCopy = {
            clipboard.setText(AnnotatedString(entry.formattedNumber))
            onShowMessage(context.getString(R.string.call_detail_copied))
          },
          onDelete = { viewModel.deleteCallEntry(entry.id) },
        )
      }
    }

    if (!isSelectionMode) {
      FloatingActionButton(
        onClick = { showDialpad = true },
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .padding(16.dp),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_dialpad),
          contentDescription = stringResource(R.string.action_dialpad),
        )
      }
    }
    }
  }

  if (showDialpad) {
    val toneGenerator = remember {
      runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 60) }.getOrNull()
    }
    DisposableEffect(toneGenerator) {
      onDispose { toneGenerator?.release() }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { showDialpad = false },
      sheetState = sheetState,
    ) {
      DialpadSheetContent(
        rawNumber = uiState.dialpadInput,
        formattedNumber = uiState.dialpadFormatted,
        matches = uiState.dialpadMatches,
        activeSims = uiState.activeSims,
        onDigit = { digit ->
          playKeyTone(toneGenerator, digit)
          viewModel.onDialpadDigit(digit)
        },
        onBackspace = viewModel::onDialpadBackspace,
        onClear = viewModel::onDialpadClear,
        onSelectMatch = { contact ->
          if (contact.phoneNumber.isNotBlank()) {
            onDialNumber(contact.phoneNumber, null)
            viewModel.onDialpadClear()
            showDialpad = false
          }
        },
        onCallWithSim = { simSlot ->
          if (uiState.dialpadInput.isNotBlank()) {
            onDialNumber(uiState.dialpadInput, simSlot)
            viewModel.onDialpadClear()
            showDialpad = false
          }
        },
      )
    }
  }

  selectedCallDetail?.let { entry ->
    val detailSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val copiedMsg = stringResource(R.string.call_detail_copied)
    val isBlocked = viewModel.isEntryBlocked(blockedKeys, entry)

    ModalBottomSheet(
      onDismissRequest = { selectedCallDetail = null },
      sheetState = detailSheetState,
    ) {
      CallDetailSheetContent(
        entry = entry,
        isBlocked = isBlocked,
        onCall = {
          selectedCallDetail = null
          if (entry.isDialable) onDialNumber(entry.rawNumber, null)
        },
        onSms = {
          selectedCallDetail = null
          if (entry.isDialable) onOpenSms(entry.rawNumber)
        },
        onOpenOrSaveContact = {
          selectedCallDetail = null
          if (entry.contactId != null) {
            onOpenContact(entry.contactId)
          } else if (entry.isDialable) {
            onSaveContact(entry.rawNumber)
          }
        },
        onToggleBlock = {
          selectedCallDetail = null
          if (isBlocked) {
            viewModel.unblockNumber(entry.rawNumber) { ok ->
              val msg = if (ok) {
                context.getString(R.string.blocklist_unblocked_msg, entry.formattedNumber)
              } else {
                context.getString(R.string.blocklist_role_needed)
              }
              onShowMessage(msg)
            }
          } else {
            handleBlockNumbers(listOf(entry.rawNumber))
          }
        },
        onCopy = {
          clipboard.setText(AnnotatedString(entry.formattedNumber))
          onShowMessage(copiedMsg)
          selectedCallDetail = null
        },
        onDelete = {
          viewModel.deleteCallEntry(entry.id)
          selectedCallDetail = null
        },
      )
    }
  }

  if (pendingDeleteCallIds.isNotEmpty()) {
    val ids = pendingDeleteCallIds
    AlertDialog(
      onDismissRequest = { pendingDeleteCallIds = emptySet() },
      title = { Text(stringResource(R.string.call_delete_confirm_title)) },
      text = { Text(stringResource(R.string.call_delete_confirm_message)) },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.deleteCallEntries(ids)
            selectedCallIds = selectedCallIds - ids
            pendingDeleteCallIds = emptySet()
          },
        ) {
          Text(stringResource(R.string.contact_delete_confirm), color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDeleteCallIds = emptySet() }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun CallLogRow(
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
private fun CallDetailSheetContent(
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

private val DialpadKeys = listOf(
  listOf("1" to "", "2" to "ABC АБВГ", "3" to "DEF ДЕЄЖ"),
  listOf("4" to "GHI ЗИІЇ", "5" to "JKL ЙКЛМ", "6" to "MNO НОПР"),
  listOf("7" to "PQRS СТУФ", "8" to "TUV ХЦЧШ", "9" to "WXYZ ЩЬЮЯ"),
  listOf("*" to "", "0" to "+", "#" to ""),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DialpadSheetContent(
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

private fun playKeyTone(toneGenerator: ToneGenerator?, digit: String) {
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
