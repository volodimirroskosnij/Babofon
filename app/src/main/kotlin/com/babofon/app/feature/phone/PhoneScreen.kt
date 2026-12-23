package com.babofon.app.feature.phone

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import com.babofon.app.R
import com.babofon.app.core.designsystem.BabofonSearchTopBar
import com.babofon.app.core.designsystem.FavoritesStrip
import com.babofon.app.core.designsystem.LongSetSaver
import com.babofon.app.core.designsystem.pagedRefreshStateItems
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.calllog.CallLogFilter
import com.babofon.app.data.calllog.CallLogItemUi

@OptIn(ExperimentalMaterial3Api::class)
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
