package com.babofon.app.feature.messages

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.designsystem.BabofonSearchTopBar
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.LongSetSaver
import com.babofon.app.core.designsystem.SimBadge
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.sms.SmsThreadItemUi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessagesScreen(
  onSettingsClick: () -> Unit,
  onOpenThread: (threadId: Long, address: String) -> Unit,
  onDialNumber: (String) -> Unit,
  onNewMessageClick: () -> Unit,
  onShowMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
  viewModel: MessagesViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val blockedKeys by viewModel.blockedKeys.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var selectedThreadIds by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
  var showSelectionMenu by remember { mutableStateOf(false) }
  var pendingDeleteThreadIds by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
  val isSelectionMode = selectedThreadIds.isNotEmpty()

  BackHandler(enabled = isSelectionMode) {
    selectedThreadIds = emptySet()
  }

  LaunchedEffect(viewModel.searchQuery, uiState.showArchived) {
    selectedThreadIds = emptySet()
  }

  val roleLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult(),
  ) {
    viewModel.refreshDefaultSmsRole()
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshDefaultSmsRole()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val handleBlock: (List<String>) -> Unit = { addresses ->
    viewModel.blockAddresses(addresses) { result ->
      when (result) {
        is BlockActionResult.Success -> {
          val msg = when {
            addresses.size == 1 && result.count > 0 ->
              context.getString(R.string.blocklist_blocked_msg, addresses.first())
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

  Column(modifier = modifier.fillMaxSize()) {
    if (isSelectionMode) {
      TopAppBar(
        windowInsets = WindowInsets(0),
        title = {
          Text(
            pluralStringResource(R.plurals.selection_count, selectedThreadIds.size, selectedThreadIds.size),
          )
        },
        navigationIcon = {
          IconButton(onClick = { selectedThreadIds = emptySet() }) {
            Icon(
              painter = painterResource(R.drawable.ic_close),
              contentDescription = stringResource(R.string.action_clear),
            )
          }
        },
        actions = {
          val selectAllThreads = {
            val allIds = uiState.threads.mapTo(LinkedHashSet(uiState.threads.size)) { it.threadId }
            if (allIds.isNotEmpty()) selectedThreadIds = allIds
          }
          IconButton(onClick = selectAllThreads) {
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
                  selectAllThreads()
                },
              )
              if (!uiState.showArchived) {
                val allSelectedPinned = uiState.threads
                  .asSequence()
                  .filter { it.threadId in selectedThreadIds }
                  .all { it.isPinned }
                DropdownMenuItem(
                  text = {
                    Text(
                      stringResource(if (allSelectedPinned) R.string.unpin_selected else R.string.pin_selected),
                    )
                  },
                  onClick = {
                    showSelectionMenu = false
                    viewModel.pinThreads(selectedThreadIds, !allSelectedPinned)
                    selectedThreadIds = emptySet()
                  },
                )
              }
              DropdownMenuItem(
                text = {
                  Text(
                    stringResource(
                      if (uiState.showArchived) R.string.unarchive_selected else R.string.archive_selected,
                    ),
                  )
                },
                onClick = {
                  showSelectionMenu = false
                  viewModel.archiveThreads(selectedThreadIds, !uiState.showArchived)
                  selectedThreadIds = emptySet()
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.blocklist_block_selected)) },
                onClick = {
                  showSelectionMenu = false
                  val addresses = uiState.threads
                    .filter { it.threadId in selectedThreadIds }
                    .map { it.address }
                  selectedThreadIds = emptySet()
                  if (addresses.isNotEmpty()) handleBlock(addresses)
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.sms_mark_read)) },
                onClick = {
                  showSelectionMenu = false
                  viewModel.markThreadsRead(selectedThreadIds)
                  selectedThreadIds = emptySet()
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_selected), color = MaterialTheme.colorScheme.error) },
                onClick = {
                  showSelectionMenu = false
                  pendingDeleteThreadIds = selectedThreadIds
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
        placeholder = stringResource(R.string.search_messages_hint),
        onSettingsClick = onSettingsClick,
      )
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
      ) {
      if (!uiState.isDefaultSms) {
        item(key = "role_banner", contentType = "role_banner") {
          Surface(
            onClick = {
              runCatching { roleLauncher.launch(viewModel.requestDefaultSmsIntent()) }
            },
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 4.dp),
          ) {
            Text(
              text = stringResource(R.string.sms_default_role_required),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(12.dp),
            )
          }
        }
      }

      item(key = "tabs_filter", contentType = "filters") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = !uiState.showArchived,
            onClick = {
              selectedThreadIds = emptySet()
              viewModel.onShowArchivedChange(false)
            },
            label = { Text(stringResource(R.string.sms_tab_all)) },
          )
          FilterChip(
            selected = uiState.showArchived,
            onClick = {
              selectedThreadIds = emptySet()
              viewModel.onShowArchivedChange(true)
            },
            label = { Text(stringResource(R.string.sms_tab_archived)) },
          )
        }
      }

      if (uiState.threads.isEmpty()) {
        item(key = "empty_threads", contentType = "empty") {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(32.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = stringResource(
                if (uiState.showArchived) R.string.sms_archived_empty else R.string.sms_empty,
              ),
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      items(
        items = uiState.threads,
        key = { it.threadId },
        contentType = { "message_thread" },
      ) { thread ->
        val isSelected = thread.threadId in selectedThreadIds
        val threadBlocked = viewModel.isThreadBlocked(blockedKeys, thread)
        ThreadRow(
          thread = thread,
          isSelected = isSelected,
          isSelectionMode = isSelectionMode,
          isBlocked = threadBlocked,
          onClick = {
            if (isSelectionMode) {
              selectedThreadIds = if (isSelected) selectedThreadIds - thread.threadId else selectedThreadIds + thread.threadId
            } else {
              onOpenThread(thread.threadId, thread.address)
            }
          },
          onLongClick = {
            selectedThreadIds = if (isSelected) selectedThreadIds - thread.threadId else selectedThreadIds + thread.threadId
          },
          onTogglePin = { viewModel.togglePin(thread) },
          onToggleArchive = { viewModel.toggleArchive(thread) },
          onToggleBlock = { currentlyBlocked ->
            if (currentlyBlocked) {
              viewModel.unblockAddress(thread.address) { ok ->
                if (ok) {
                  onShowMessage(context.getString(R.string.blocklist_unblocked_msg, thread.displayName))
                } else {
                  onShowMessage(context.getString(R.string.blocklist_role_needed))
                }
              }
            } else {
              handleBlock(listOf(thread.address))
            }
          },
          onMarkRead = { viewModel.markRead(thread.threadId) },
          onCall = { onDialNumber(thread.address) },
          onDelete = { pendingDeleteThreadIds = setOf(thread.threadId) },
        )
      }
    }

    if (!isSelectionMode) {
      FloatingActionButton(
        onClick = onNewMessageClick,
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .padding(16.dp),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_edit),
          contentDescription = stringResource(R.string.action_new_message),
        )
      }
    }
    }
  }

  if (pendingDeleteThreadIds.isNotEmpty()) {
    val ids = pendingDeleteThreadIds
    val deleteMessage = if (ids.size > 1) {
      pluralStringResource(R.plurals.sms_delete_threads_message, ids.size, ids.size)
    } else {
      stringResource(R.string.sms_delete_thread_message)
    }
    AlertDialog(
      onDismissRequest = { pendingDeleteThreadIds = emptySet() },
      title = { Text(stringResource(R.string.sms_delete_thread_title)) },
      text = { Text(deleteMessage) },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.deleteThreads(ids) { ok ->
              if (!ok) {
                onShowMessage(context.getString(R.string.sms_default_role_required))
              }
            }
            selectedThreadIds = selectedThreadIds - ids
            pendingDeleteThreadIds = emptySet()
          },
        ) {
          Text(stringResource(R.string.contact_delete_confirm), color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDeleteThreadIds = emptySet() }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThreadRow(
  thread: SmsThreadItemUi,
  isSelected: Boolean,
  isSelectionMode: Boolean,
  isBlocked: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  onTogglePin: () -> Unit,
  onToggleArchive: () -> Unit,
  onToggleBlock: (Boolean) -> Unit,
  onMarkRead: () -> Unit,
  onCall: () -> Unit,
  onDelete: () -> Unit,
) {
  var showMenu by remember { mutableStateOf(false) }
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
        onClick = onClick,
        onLongClick = onLongClick,
      )
      .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
      Box(contentAlignment = Alignment.Center) {
        ContactAvatar(
          displayName = thread.displayName,
          photoUri = thread.photoUri,
          size = 46.dp,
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
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (thread.isPinned) {
              Icon(
                painter = painterResource(R.drawable.ic_push_pin),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
              )
            }
            Text(
              text = thread.displayName,
              style = MaterialTheme.typography.bodyLarge,
              fontWeight = if (thread.unreadCount > 0) FontWeight.Bold else FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Spacer(Modifier.width(8.dp))
          Text(
            text = thread.timestampLabel,
            style = MaterialTheme.typography.labelSmall,
            color = if (thread.unreadCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
          )
        }
        Spacer(Modifier.height(3.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = thread.snippet,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (thread.unreadCount > 0) FontWeight.Medium else FontWeight.Normal,
            color = if (thread.unreadCount > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          if (thread.simSlot != null) {
            SimBadge(simSlot = thread.simSlot)
          }
          if (thread.unreadCount > 0) {
            val badgeText = if (thread.unreadCount > 99) "99+" else thread.unreadCount.toString()
            Box(
              modifier = Modifier
                .defaultMinSize(minWidth = 22.dp, minHeight = 20.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .padding(horizontal = 6.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = badgeText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
                softWrap = false,
              )
            }
          }
        }
      }
      if (!isSelectionMode) {
        Box {
          IconButton(onClick = { showMenu = true }) {
            Icon(
              painter = painterResource(R.drawable.ic_more_vert),
              contentDescription = stringResource(R.string.more_options),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
          ) {
            if (!thread.isArchived) {
              DropdownMenuItem(
                text = { Text(stringResource(if (thread.isPinned) R.string.sms_unpin else R.string.sms_pin)) },
                onClick = {
                  showMenu = false
                  onTogglePin()
                },
              )
            }
            DropdownMenuItem(
              text = { Text(stringResource(if (thread.isArchived) R.string.sms_unarchive else R.string.sms_archive)) },
              onClick = {
                showMenu = false
                onToggleArchive()
              },
            )
            DropdownMenuItem(
              text = {
                Text(stringResource(if (isBlocked) R.string.blocklist_unblock else R.string.blocklist_block))
              },
              onClick = {
                showMenu = false
                onToggleBlock(isBlocked)
              },
            )
            if (thread.unreadCount > 0) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.sms_mark_read)) },
                onClick = {
                  showMenu = false
                  onMarkRead()
                },
              )
            }
            if (!thread.isReadOnly) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.action_call)) },
                onClick = {
                  showMenu = false
                  onCall()
                },
              )
            }
            DropdownMenuItem(
              text = { Text(stringResource(R.string.sms_delete_thread), color = MaterialTheme.colorScheme.error) },
              onClick = {
                showMenu = false
                onDelete()
              },
            )
          }
        }
      }
  }
}
