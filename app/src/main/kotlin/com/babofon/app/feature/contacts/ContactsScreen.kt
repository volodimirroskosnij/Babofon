package com.babofon.app.feature.contacts

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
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
import com.babofon.app.core.designsystem.pagedRefreshStateItems
import com.babofon.app.core.model.ContactRowUi
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.contacts.ContactAccountFilter
import com.babofon.app.feature.settings.ContactAccountsPickerDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen(
  onSettingsClick: () -> Unit,
  onContactClick: (Long) -> Unit,
  onCallNumber: (String) -> Unit,
  onSmsNumber: (String) -> Unit,
  onAddContactClick: () -> Unit,
  onShowMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
  viewModel: ContactsViewModel = hiltViewModel(),
) {
  val favorites by viewModel.favorites.collectAsStateWithLifecycle()
  val contactAccountFilter by viewModel.contactAccountFilter.collectAsStateWithLifecycle()
  val contactAccountOptions by viewModel.contactAccountOptions.collectAsStateWithLifecycle()
  val isLoadingContactAccounts by viewModel.isLoadingContactAccounts.collectAsStateWithLifecycle()
  val lazyContacts = viewModel.pagedContacts.collectAsLazyPagingItems()
  val searchQuery = viewModel.searchQuery
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current

  var selectedContactIds by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
  var showSelectionMenu by remember { mutableStateOf(false) }
  var pendingDeleteContactIds by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
  var showAccountsDialog by rememberSaveable { mutableStateOf(false) }
  val isSelectionMode = selectedContactIds.isNotEmpty()

  BackHandler(enabled = isSelectionMode) {
    selectedContactIds = emptySet()
  }

  LaunchedEffect(searchQuery) {
    selectedContactIds = emptySet()
  }

  val selectAllAction = {
    viewModel.selectAllContacts { allIds ->
      if (allIds.isNotEmpty()) {
        selectedContactIds = allIds
      }
    }
  }

  val handleBlockSelected: (Set<Long>) -> Unit = { ids ->
    viewModel.blockContacts(ids) { numberCount, result ->
      when {
        numberCount == 0 || result == null ->
          onShowMessage(context.getString(R.string.contacts_no_numbers_selected))
        result is BlockActionResult.Success -> {
          val msg = if (result.count > 0) {
            context.getString(R.string.blocklist_blocked_count, result.count)
          } else {
            context.getString(R.string.blocklist_none_added)
          }
          onShowMessage(msg)
        }
        result is BlockActionResult.EmergencyBlocked ->
          onShowMessage(context.getString(R.string.blocklist_emergency_error))
        result is BlockActionResult.RoleRequired ->
          onShowMessage(context.getString(R.string.blocklist_role_needed))
        result is BlockActionResult.Error ->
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
            pluralStringResource(R.plurals.selection_count, selectedContactIds.size, selectedContactIds.size),
          )
        },
        navigationIcon = {
          IconButton(onClick = { selectedContactIds = emptySet() }) {
            Icon(
              painter = painterResource(R.drawable.ic_close),
              contentDescription = stringResource(R.string.action_clear),
            )
          }
        },
        actions = {
          IconButton(onClick = selectAllAction) {
            Icon(
              painter = painterResource(R.drawable.ic_check),
              contentDescription = stringResource(R.string.action_select_all),
            )
          }
          IconButton(onClick = { pendingDeleteContactIds = selectedContactIds }) {
            Icon(
              painter = painterResource(R.drawable.ic_delete),
              contentDescription = stringResource(R.string.delete_selected),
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
                  selectAllAction()
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.contact_favorite_add)) },
                onClick = {
                  showSelectionMenu = false
                  val ids = selectedContactIds
                  selectedContactIds = emptySet()
                  viewModel.setContactsFavorite(ids, true) { ok, count ->
                    if (ok) {
                      onShowMessage(
                        context.resources.getQuantityString(R.plurals.contacts_favorite_added, count, count),
                      )
                    }
                  }
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.contact_favorite_remove)) },
                onClick = {
                  showSelectionMenu = false
                  val ids = selectedContactIds
                  selectedContactIds = emptySet()
                  viewModel.setContactsFavorite(ids, false) { ok, count ->
                    if (ok) {
                      onShowMessage(
                        context.resources.getQuantityString(R.plurals.contacts_favorite_removed, count, count),
                      )
                    }
                  }
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.contacts_copy_numbers)) },
                onClick = {
                  showSelectionMenu = false
                  val ids = selectedContactIds
                  selectedContactIds = emptySet()
                  viewModel.copySelectedNumbers(ids) { numbers ->
                    if (numbers.isEmpty()) {
                      onShowMessage(context.getString(R.string.contacts_no_numbers_selected))
                    } else {
                      clipboard.setText(AnnotatedString(numbers.joinToString("\n")))
                      onShowMessage(
                        context.resources.getQuantityString(
                          R.plurals.contacts_copied_numbers,
                          numbers.size,
                          numbers.size,
                        ),
                      )
                    }
                  }
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.blocklist_block_selected)) },
                onClick = {
                  showSelectionMenu = false
                  val ids = selectedContactIds
                  selectedContactIds = emptySet()
                  handleBlockSelected(ids)
                },
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_selected), color = MaterialTheme.colorScheme.error) },
                onClick = {
                  showSelectionMenu = false
                  pendingDeleteContactIds = selectedContactIds
                },
              )
            }
          }
        },
      )
    } else {
      BabofonSearchTopBar(
        query = searchQuery,
        onQueryChange = viewModel::onSearchQueryChange,
        placeholder = stringResource(R.string.search_contacts_hint),
        onSettingsClick = onSettingsClick,
      )
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
      ) {
        if (searchQuery.isBlank() && favorites.isNotEmpty()) {
        item(key = "favorites", contentType = "favorites") {
          FavoritesStrip(
            favorites = favorites,
            onFavoriteCall = { fav ->
              if (!isSelectionMode) {
                if (fav.phoneNumber.isNotBlank()) {
                  onCallNumber(fav.phoneNumber)
                } else {
                  onContactClick(fav.id)
                }
              }
            },
          )
        }
      }

      if (contactAccountFilter?.isNone == true && searchQuery.isBlank() && lazyContacts.itemCount == 0) {
        item(key = "no_account_selected", contentType = "no_account_selected") {
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 20.dp, vertical = 28.dp),
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(52.dp),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(
                    painter = painterResource(R.drawable.ic_people),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(26.dp),
                  )
                }
              }
              Text(
                text = stringResource(R.string.contacts_no_account_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
              )
              Text(
                text = stringResource(R.string.contacts_no_account_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
              Spacer(Modifier.height(2.dp))
              Button(
                onClick = {
                  viewModel.refreshContactAccounts()
                  showAccountsDialog = true
                },
                shape = RoundedCornerShape(14.dp),
              ) {
                Text(stringResource(R.string.contacts_choose_account_btn))
              }
            }
          }
        }
      } else {
        pagedRefreshStateItems(
          loadState = lazyContacts.loadState.refresh,
          itemCount = lazyContacts.itemCount,
          emptyTextRes = R.string.contacts_empty,
          keyPrefix = "contacts",
        )
      }

      items(
        count = lazyContacts.itemCount,
        key = lazyContacts.itemKey { item ->
          when (item) {
            is ContactsListItem.Header -> "hdr_${item.letter}_${item.firstContactId}"
            is ContactsListItem.Contact -> "cnt_${item.row.id}"
          }
        },
        contentType = lazyContacts.itemContentType { item ->
          when (item) {
            is ContactsListItem.Header -> "section_header"
            is ContactsListItem.Contact -> "contact_row"
          }
        },
      ) { index ->
        when (val item = lazyContacts[index]) {
          is ContactsListItem.Header -> {
            Text(
              text = item.letter,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
          }
          is ContactsListItem.Contact -> {
            val contact = item.row
            val isSelected = contact.id in selectedContactIds
            val rowClick = remember(contact.id, isSelectionMode, isSelected) {
              {
                if (isSelectionMode) {
                  selectedContactIds = if (isSelected) {
                    selectedContactIds - contact.id
                  } else {
                    selectedContactIds + contact.id
                  }
                } else {
                  onContactClick(contact.id)
                }
              }
            }
            val rowLongClick = remember(contact.id, isSelected) {
              {
                selectedContactIds = if (isSelected) {
                  selectedContactIds - contact.id
                } else {
                  selectedContactIds + contact.id
                }
              }
            }
            val callClick = remember(contact.phoneNumber) { { onCallNumber(contact.phoneNumber) } }
            val smsClick = remember(contact.phoneNumber) { { onSmsNumber(contact.phoneNumber) } }
            ContactRow(
              contact = contact,
              isSelected = isSelected,
              isSelectionMode = isSelectionMode,
              onRowClick = rowClick,
              onRowLongClick = rowLongClick,
              onCallClick = callClick,
              onSmsClick = smsClick,
            )
          }
          null -> Unit
        }
      }
    }

      if (!isSelectionMode) {
        FloatingActionButton(
          onClick = onAddContactClick,
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(16.dp),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = stringResource(R.string.action_add_contact),
          )
        }
      }
    }
  }

  if (pendingDeleteContactIds.isNotEmpty()) {
    AlertDialog(
      onDismissRequest = { pendingDeleteContactIds = emptySet() },
      title = { Text(stringResource(R.string.contact_delete_plural_title)) },
      text = {
        Text(
          pluralStringResource(
            R.plurals.contact_delete_plural_message,
            pendingDeleteContactIds.size,
            pendingDeleteContactIds.size,
          ),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            val idsToDelete = pendingDeleteContactIds
            pendingDeleteContactIds = emptySet()
            selectedContactIds = emptySet()
            viewModel.deleteContacts(idsToDelete) { deleted ->
              if (deleted > 0) {
                onShowMessage(
                  context.resources.getQuantityString(R.plurals.contacts_deleted_count, deleted, deleted),
                )
              }
            }
          },
        ) {
          Text(
            stringResource(R.string.contact_delete_confirm),
            color = MaterialTheme.colorScheme.error,
          )
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDeleteContactIds = emptySet() }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }

  if (showAccountsDialog) {
    ContactAccountsPickerDialog(
      initialFilter = contactAccountFilter ?: ContactAccountFilter.None,
      options = contactAccountOptions,
      isLoadingOptions = isLoadingContactAccounts,
      onSave = viewModel::setContactAccountFilter,
      onDismiss = { showAccountsDialog = false },
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContactRow(
  contact: ContactRowUi,
  isSelected: Boolean,
  isSelectionMode: Boolean,
  onRowClick: () -> Unit,
  onRowLongClick: () -> Unit,
  onCallClick: () -> Unit,
  onSmsClick: () -> Unit,
) {
  val hasPhone = contact.phoneNumber.isNotBlank()
  val primaryEmail = contact.primaryEmail
  val subtitle = when {
    hasPhone -> contact.phoneNumber
    !primaryEmail.isNullOrBlank() -> primaryEmail
    else -> stringResource(R.string.contacts_no_phone)
  }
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
      .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(contentAlignment = Alignment.Center) {
      ContactAvatar(
        displayName = contact.displayName,
        photoUri = contact.photoUri,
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
        text = contact.displayName,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    QuickActionButtons(
      onCallClick = onCallClick,
      onSmsClick = onSmsClick,
      enabled = hasPhone && !isSelectionMode,
    )
  }
}
