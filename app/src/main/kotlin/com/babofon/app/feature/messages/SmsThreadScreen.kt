package com.babofon.app.feature.messages

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import com.babofon.app.R
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.SimBadge
import com.babofon.app.core.designsystem.SmsComposeWarningDialog
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.sms.SmsDeliveryStatus
import com.babofon.app.data.sms.SmsMessageUi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmsThreadScreen(
  onBackClick: () -> Unit,
  onDialNumber: (String) -> Unit,
  onOpenContact: (Long) -> Unit,
  onSaveContact: (String) -> Unit,
  routeThreadId: Long = -1L,
  routeAddress: String = "",
  routeBody: String = "",
  routeConfirmed: Boolean = false,
  onShowMessage: (String) -> Unit = {},
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
  viewModel: SmsThreadViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val lengthInfo by viewModel.lengthInfo.collectAsStateWithLifecycle()
  val smsComposeWarningEnabled by viewModel.smsComposeWarningEnabled.collectAsStateWithLifecycle()
  val lazyMessages = viewModel.pagedMessages.collectAsLazyPagingItems()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val focusManager = LocalFocusManager.current
  val composerFocusRequester = remember { FocusRequester() }
  val listState = rememberLazyListState()
  var showMenu by remember { mutableStateOf(false) }
  val isBlocked = uiState.isBlocked
  var showDeleteThreadDialog by rememberSaveable { mutableStateOf(false) }
  var selectedMessage by remember { mutableStateOf<SmsMessageUi?>(null) }
  var pendingDeleteMessageId by rememberSaveable { mutableStateOf<Long?>(null) }
  var warningConfirmedThisVisit by rememberSaveable { mutableStateOf(viewModel.initialWarningConfirmed) }
  var showComposeWarning by rememberSaveable { mutableStateOf(false) }
  var focusComposerAfterWarning by remember { mutableStateOf(false) }
  var lastSyncedRouteKey by rememberSaveable {
    mutableStateOf("$routeThreadId|$routeAddress|$routeBody")
  }
  val needsComposeWarning = smsComposeWarningEnabled && !warningConfirmedThisVisit

  LaunchedEffect(routeThreadId, routeAddress, routeBody, routeConfirmed) {
    val currentKey = "$routeThreadId|$routeAddress|$routeBody"
    if (currentKey != lastSyncedRouteKey) {
      lastSyncedRouteKey = currentKey
      showDeleteThreadDialog = false
      pendingDeleteMessageId = null
      selectedMessage = null
      showComposeWarning = false
      warningConfirmedThisVisit = routeConfirmed
    } else if (routeConfirmed) {
      warningConfirmedThisVisit = true
    }
    viewModel.syncRouteArgs(routeThreadId, routeAddress, routeBody)
  }

  LaunchedEffect(focusComposerAfterWarning) {
    if (focusComposerAfterWarning) {
      focusComposerAfterWarning = false
      composerFocusRequester.requestFocus()
    }
  }

  DisposableEffect(lifecycleOwner, uiState.threadId, uiState.address) {
    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
      viewModel.setThreadActive(true)
    }
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> viewModel.setThreadActive(true)
        Lifecycle.Event.ON_PAUSE -> viewModel.setThreadActive(false)
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      viewModel.setThreadActive(false)
    }
  }

  val latestMessage = if (lazyMessages.itemCount > 0) lazyMessages.peek(0) else null
  LaunchedEffect(latestMessage?.id) {
    if (latestMessage != null) {
      viewModel.onMarkReadIfNeeded()
      if (!latestMessage.isIncoming || listState.firstVisibleItemIndex <= 1) {
        listState.animateScrollToItem(0)
      }
    }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          val canOpenOrSaveContact = uiState.contactId != null || (!uiState.isReadOnly && uiState.address.isNotBlank())
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(enabled = canOpenOrSaveContact) {
                val cid = uiState.contactId
                if (cid != null) {
                  onOpenContact(cid)
                } else if (!uiState.isReadOnly && uiState.address.isNotBlank()) {
                  onSaveContact(uiState.address)
                }
              },
            verticalAlignment = Alignment.CenterVertically,
          ) {
            ContactAvatar(
              displayName = uiState.displayName,
              photoUri = uiState.photoUri,
              size = 36.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column {
              Text(
                text = uiState.displayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (uiState.displayName != uiState.address && uiState.address.isNotBlank()) {
                Text(
                  text = uiState.address,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        },
        navigationIcon = {
          IconButton(onClick = onBackClick) {
            Icon(
              painter = painterResource(R.drawable.ic_arrow_back),
              contentDescription = stringResource(R.string.action_back),
            )
          }
        },
        actions = {
          if (!uiState.isReadOnly && uiState.address.isNotBlank()) {
            IconButton(onClick = { onDialNumber(uiState.address) }) {
              Icon(
                painter = painterResource(R.drawable.ic_call),
                contentDescription = stringResource(R.string.action_call),
              )
            }
          }
          Box {
            IconButton(onClick = { showMenu = true }) {
              Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.more_options),
              )
            }
            DropdownMenu(
              expanded = showMenu,
              onDismissRequest = { showMenu = false },
            ) {
              if (uiState.threadId > 0L) {
                if (!uiState.isArchived) {
                  DropdownMenuItem(
                    text = { Text(stringResource(if (uiState.isPinned) R.string.sms_unpin else R.string.sms_pin)) },
                    onClick = {
                      showMenu = false
                      viewModel.togglePin()
                    },
                  )
                }
                DropdownMenuItem(
                  text = { Text(stringResource(if (uiState.isArchived) R.string.sms_unarchive else R.string.sms_archive)) },
                  onClick = {
                    showMenu = false
                    viewModel.toggleArchive()
                  },
                )
              }
              if (uiState.address.isNotBlank()) {
                DropdownMenuItem(
                  text = { Text(stringResource(if (isBlocked) R.string.blocklist_unblock else R.string.blocklist_block)) },
                  onClick = {
                    showMenu = false
                    viewModel.toggleBlock { blockedNow, result ->
                      val msg = when {
                        !blockedNow && result == null -> context.getString(R.string.blocklist_unblocked_msg, uiState.displayName)
                        result is BlockActionResult.EmergencyBlocked -> context.getString(R.string.blocklist_emergency_error)
                        result is BlockActionResult.RoleRequired -> context.getString(R.string.blocklist_role_needed)
                        result is BlockActionResult.Error -> result.message
                        else -> context.getString(R.string.blocklist_blocked_msg, uiState.displayName)
                      }
                      onShowMessage(msg)
                    }
                  },
                )
              }
              if (uiState.threadId > 0L) {
                DropdownMenuItem(
                  text = { Text(stringResource(R.string.sms_delete_thread), color = MaterialTheme.colorScheme.error) },
                  onClick = {
                    showMenu = false
                    showDeleteThreadDialog = true
                  },
                )
              }
            }
          }
        },
      )
    },
    bottomBar = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
      ) {
        if (uiState.isReadOnly) {
          Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = stringResource(R.string.sms_readonly_notice),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(16.dp),
            )
          }
        } else {
          Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
              if (lengthInfo.segments > 0) {
                val len = lengthInfo
                val limitText = stringResource(
                  R.string.sms_segments_counter,
                  len.usedInCurrentSegment,
                  len.segmentCapacity,
                  len.segments,
                )
                Text(
                  text = limitText,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier
                    .align(Alignment.End)
                    .padding(bottom = 4.dp, end = 6.dp),
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                if (uiState.activeSims.size >= 2) {
                  Surface(
                    onClick = viewModel::cycleSelectedSim,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.padding(bottom = 6.dp),
                  ) {
                    Text(
                      text = stringResource(R.string.sim_slot_n, uiState.selectedSimSlot),
                      style = MaterialTheme.typography.labelLarge,
                      fontWeight = FontWeight.SemiBold,
                      color = MaterialTheme.colorScheme.onSecondaryContainer,
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    )
                  }
                }
                OutlinedTextField(
                  value = viewModel.draftText,
                  onValueChange = { text ->
                    if (needsComposeWarning) {
                      focusManager.clearFocus()
                      showComposeWarning = true
                    } else {
                      viewModel.onDraftChange(text)
                    }
                  },
                  placeholder = { Text(stringResource(R.string.sms_input_hint)) },
                  maxLines = 5,
                  shape = RoundedCornerShape(24.dp),
                  modifier = Modifier
                    .weight(1f)
                    .focusRequester(composerFocusRequester)
                    .onFocusChanged { focusState ->
                      if (focusState.isFocused && needsComposeWarning) {
                        focusManager.clearFocus()
                        showComposeWarning = true
                      }
                    },
                )
                FilledIconButton(
                  onClick = {
                    if (needsComposeWarning) {
                      focusManager.clearFocus()
                      showComposeWarning = true
                    } else {
                      viewModel.sendMessage { needsRole ->
                        onShowMessage(
                          context.getString(
                            if (needsRole) R.string.sms_default_role_required else R.string.sms_send_failed,
                          ),
                        )
                      }
                    }
                  },
                  enabled = viewModel.draftText.isNotBlank(),
                  modifier = Modifier.padding(bottom = 4.dp),
                ) {
                  Icon(
                    painter = painterResource(R.drawable.ic_send),
                    contentDescription = stringResource(R.string.sms_send),
                  )
                }
              }
            }
          }
        }
      }
    },
  ) { innerPadding ->
    LazyColumn(
      state = listState,
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      reverseLayout = true,
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      items(
        count = lazyMessages.itemCount,
        key = lazyMessages.itemKey { it.id },
        contentType = lazyMessages.itemContentType { "sms_bubble" },
      ) { index ->
        val msg = lazyMessages[index] ?: return@items
        SmsBubble(
          message = msg,
          showSimBadge = uiState.activeSims.size >= 2,
          onClick = {
            if (msg.status == SmsDeliveryStatus.FAILED) {
              viewModel.retryFailedMessage(msg) { needsRole ->
                onShowMessage(
                  context.getString(
                    if (needsRole) R.string.sms_default_role_required else R.string.sms_send_failed,
                  ),
                )
              }
            }
          },
          onLongClick = { selectedMessage = msg },
        )
      }
    }
  }

  selectedMessage?.let { msg ->
    val clipboard = LocalClipboardManager.current
    AlertDialog(
      onDismissRequest = { selectedMessage = null },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          TextButton(
            onClick = {
              clipboard.setText(AnnotatedString(msg.body))
              onShowMessage(context.getString(R.string.sms_copied))
              selectedMessage = null
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(stringResource(R.string.sms_copy_text))
          }
          TextButton(
            onClick = {
              selectedMessage = null
              pendingDeleteMessageId = msg.id
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(stringResource(R.string.sms_delete_message), color = MaterialTheme.colorScheme.error)
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { selectedMessage = null }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }

  pendingDeleteMessageId?.let { msgId ->
    AlertDialog(
      onDismissRequest = { pendingDeleteMessageId = null },
      title = { Text(stringResource(R.string.sms_delete_message_title)) },
      text = { Text(stringResource(R.string.sms_delete_message_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.deleteMessage(msgId) { ok ->
              if (!ok) {
                onShowMessage(context.getString(R.string.sms_default_role_required))
              }
            }
            pendingDeleteMessageId = null
          },
        ) {
          Text(stringResource(R.string.contact_delete_confirm), color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDeleteMessageId = null }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }

  if (showDeleteThreadDialog) {
    AlertDialog(
      onDismissRequest = { showDeleteThreadDialog = false },
      title = { Text(stringResource(R.string.sms_delete_thread_title)) },
      text = { Text(stringResource(R.string.sms_delete_thread_message)) },
      confirmButton = {
        TextButton(
          onClick = {
            showDeleteThreadDialog = false
            viewModel.deleteThread { deleted ->
              if (deleted) {
                onBackClick()
              } else {
                onShowMessage(context.getString(R.string.sms_default_role_required))
              }
            }
          },
        ) {
          Text(stringResource(R.string.contact_delete_confirm), color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteThreadDialog = false }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }

  if (showComposeWarning) {
    SmsComposeWarningDialog(
      onConfirm = {
        warningConfirmedThisVisit = true
        showComposeWarning = false
        focusComposerAfterWarning = true
      },
      onDismiss = {
        showComposeWarning = false
        focusManager.clearFocus()
      },
    )
  }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SmsBubble(
  message: SmsMessageUi,
  showSimBadge: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
) {
  val isIncoming = message.isIncoming
  val bubbleColor = when {
    message.status == SmsDeliveryStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
    isIncoming -> MaterialTheme.colorScheme.surfaceVariant
    else -> MaterialTheme.colorScheme.primaryContainer
  }
  val textColor = when {
    message.status == SmsDeliveryStatus.FAILED -> MaterialTheme.colorScheme.onErrorContainer
    isIncoming -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.onPrimaryContainer
  }

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = if (isIncoming) Arrangement.Start else Arrangement.End,
  ) {
    Surface(
      shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isIncoming) 4.dp else 18.dp,
        bottomEnd = if (isIncoming) 18.dp else 4.dp,
      ),
      color = bubbleColor,
      modifier = Modifier
        .widthIn(max = 300.dp)
        .combinedClickable(
          onClick = onClick,
          onLongClick = onLongClick,
        ),
    ) {
      Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(
          text = message.body,
          style = MaterialTheme.typography.bodyLarge,
          color = textColor,
        )
        FlowRow(
          modifier = Modifier.padding(top = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = message.timestampLabel,
            style = MaterialTheme.typography.labelSmall,
            color = textColor.copy(alpha = 0.7f),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.align(Alignment.CenterVertically),
          )
          if (showSimBadge && message.simSlot != null) {
            SimBadge(
              simSlot = message.simSlot,
              modifier = Modifier.align(Alignment.CenterVertically),
            )
          }
          if (!isIncoming) {
            val statusText = when (message.status) {
              SmsDeliveryStatus.SENDING -> stringResource(R.string.sms_status_sending)
              SmsDeliveryStatus.SENT -> stringResource(R.string.sms_status_sent)
              SmsDeliveryStatus.DELIVERED -> stringResource(R.string.sms_status_delivered)
              SmsDeliveryStatus.FAILED -> stringResource(R.string.sms_status_failed)
              SmsDeliveryStatus.INCOMING -> ""
            }
            if (statusText.isNotEmpty()) {
              Text(
                text = "• $statusText",
                style = MaterialTheme.typography.labelSmall,
                color = if (message.status == SmsDeliveryStatus.FAILED) {
                  MaterialTheme.colorScheme.error
                } else {
                  textColor.copy(alpha = 0.75f)
                },
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.align(Alignment.CenterVertically),
              )
            }
          }
        }
      }
    }
  }
}
