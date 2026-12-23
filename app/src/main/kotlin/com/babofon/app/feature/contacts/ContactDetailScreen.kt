package com.babofon.app.feature.contacts

import android.content.Intent
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.EnlargedContactPhotoBanner
import com.babofon.app.core.designsystem.QuickActionButtons
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.feature.contacts.model.ContactDetail
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactDetailScreen(
  onBackClick: () -> Unit,
  onEditClick: (Long) -> Unit,
  onCallNumber: (String) -> Unit,
  onSmsNumber: (String) -> Unit,
  onShowMessage: (String) -> Unit = {},
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
  viewModel: ContactDetailViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val isBlocked by viewModel.isBlocked.collectAsStateWithLifecycle()
  val enlargedContactPhoto by viewModel.enlargedContactPhoto.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current
  var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
  var showMenu by remember { mutableStateOf(false) }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.load()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val detail = uiState.detail

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {},
        navigationIcon = {
          IconButton(onClick = onBackClick) {
            Icon(
              painter = painterResource(R.drawable.ic_arrow_back),
              contentDescription = stringResource(R.string.action_back),
            )
          }
        },
        actions = {
          if (detail != null) {
            IconButton(onClick = viewModel::toggleFavorite) {
              Icon(
                painter = painterResource(if (detail.isFavorite) R.drawable.ic_star else R.drawable.ic_star_outline),
                contentDescription = stringResource(
                  if (detail.isFavorite) R.string.contact_favorite_remove else R.string.contact_favorite_add,
                ),
                tint = if (detail.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            IconButton(onClick = { onEditClick(detail.contactId) }) {
              Icon(
                painter = painterResource(R.drawable.ic_edit),
                contentDescription = stringResource(R.string.contact_edit),
              )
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
                if (detail.phones.isNotEmpty()) {
                  DropdownMenuItem(
                    text = {
                      Text(stringResource(if (isBlocked) R.string.blocklist_unblock else R.string.blocklist_block))
                    },
                    onClick = {
                      showMenu = false
                      viewModel.toggleBlockContact { blockedNow, result ->
                        val msg = when {
                          !blockedNow && result == null ->
                            context.getString(R.string.blocklist_unblocked_msg, detail.displayName)
                          result is BlockActionResult.EmergencyBlocked ->
                            context.getString(R.string.blocklist_emergency_error)
                          result is BlockActionResult.RoleRequired ->
                            context.getString(R.string.blocklist_role_needed)
                          result is BlockActionResult.Error -> result.message
                          else -> context.getString(R.string.blocklist_blocked_msg, detail.displayName)
                        }
                        onShowMessage(msg)
                      }
                    },
                  )
                }
                DropdownMenuItem(
                  text = { Text(stringResource(R.string.contact_delete), color = MaterialTheme.colorScheme.error) },
                  onClick = {
                    showMenu = false
                    showDeleteDialog = true
                  },
                )
              }
            }
          }
        },
      )
    },
  ) { innerPadding ->
    when {
      (uiState.isLoading && detail == null) ||
        (detail != null && enlargedContactPhoto == null) -> {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator()
        }
      }
      detail == null -> {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = stringResource(R.string.contact_not_found),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      else -> {
        ContactDetailContent(
          detail = detail,
          enlargedContactPhoto = enlargedContactPhoto == true,
          onCallNumber = onCallNumber,
          onSmsNumber = onSmsNumber,
          onShowMessage = onShowMessage,
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
        )
      }
    }
  }

  if (showDeleteDialog) {
    AlertDialog(
      onDismissRequest = { showDeleteDialog = false },
      title = { Text(stringResource(R.string.contact_delete_title)) },
      text = { Text(stringResource(R.string.contact_delete_message)) },
      confirmButton = {
        TextButton(
          onClick = {
            showDeleteDialog = false
            viewModel.deleteContact { deleted ->
              if (deleted) {
                onBackClick()
              } else {
                onShowMessage(context.getString(R.string.contact_save_error))
              }
            }
          },
        ) {
          Text(stringResource(R.string.contact_delete_confirm), color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteDialog = false }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }
}

@Composable
private fun ContactDetailContent(
  detail: ContactDetail,
  enlargedContactPhoto: Boolean,
  onCallNumber: (String) -> Unit,
  onSmsNumber: (String) -> Unit,
  onShowMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current

  BoxWithConstraints(modifier = modifier) {
    val bannerHeight = (maxHeight * 0.48f).coerceIn(220.dp, 440.dp)
    val showBanner = enlargedContactPhoto && !detail.photoUri.isNullOrBlank()

    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      if (showBanner) {
        EnlargedContactPhotoBanner(
          displayName = detail.displayName,
          photoUri = detail.photoUri,
          modifier = Modifier
            .fillMaxWidth()
            .height(bannerHeight),
          shape = RoundedCornerShape(24.dp),
        )
      } else {
        ContactAvatar(
          displayName = detail.displayName,
          photoUri = detail.photoUri,
          size = 92.dp,
        )
      }

      Text(
        text = detail.displayName,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
      )

      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
      ) {
        val accountText = detail.account.accountName ?: stringResource(R.string.contact_account_device)
        Text(
          text = accountText,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
      }

      val primaryPhone = detail.phones.firstOrNull()?.number
      if (!primaryPhone.isNullOrBlank()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Button(
            onClick = { onCallNumber(primaryPhone) },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier.weight(1.35f),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_call),
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.action_call),
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
          FilledTonalButton(
            onClick = { onSmsNumber(primaryPhone) },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier.weight(1f),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_chat_bubble_outline),
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.action_sms),
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

    if (detail.phones.isNotEmpty()) {
      DetailSectionCard(title = stringResource(R.string.contact_section_phones)) {
        detail.phones.forEach { phone ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(text = phone.number, style = MaterialTheme.typography.bodyLarge)
              Text(
                text = phone.customLabel?.takeIf { it.isNotBlank() } ?: phoneLabelText(phone.label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            QuickActionButtons(
              onCallClick = { onCallNumber(phone.number) },
              onSmsClick = { onSmsNumber(phone.number) },
            )
          }
        }
      }
    }

    if (detail.emails.isNotEmpty()) {
      DetailSectionCard(title = stringResource(R.string.contact_section_emails)) {
        detail.emails.forEach { email ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", email.address, null))
                runCatching { context.startActivity(intent) }.onFailure {
                  onShowMessage(context.getString(R.string.error_no_email_app))
                }
              }
              .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_email),
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column {
              Text(text = email.address, style = MaterialTheme.typography.bodyLarge)
              Text(
                text = email.customLabel?.takeIf { it.isNotBlank() } ?: emailLabelText(email.label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    if (detail.address.isNotBlank() || detail.birthday.isNotBlank() || detail.note.isNotBlank()) {
      DetailSectionCard(title = stringResource(R.string.contact_section_info)) {
        if (detail.address.isNotBlank()) {
          InfoIconRow(
            iconRes = R.drawable.ic_location_on,
            label = stringResource(R.string.contact_address_hint),
            value = detail.address,
          )
        }
        if (detail.birthday.isNotBlank()) {
          InfoIconRow(
            iconRes = R.drawable.ic_cake,
            label = stringResource(R.string.contact_birthday_label),
            value = detail.birthday,
          )
        }
        if (detail.note.isNotBlank()) {
          InfoIconRow(
            iconRes = R.drawable.ic_notes,
            label = stringResource(R.string.contact_note_hint),
            value = detail.note,
          )
        }
      }
    }

    Spacer(Modifier.height(16.dp))
    }
  }
}

@Composable
private fun DetailSectionCard(
  title: String,
  content: @Composable () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
      )
      content()
    }
  }
}

@Composable
private fun InfoIconRow(
  @DrawableRes iconRes: Int,
  label: String,
  value: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.Top,
  ) {
    Icon(
      painter = painterResource(iconRes),
      contentDescription = label,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier
        .padding(top = 2.dp)
        .size(20.dp),
    )
    Spacer(Modifier.width(12.dp))
    Column {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
  }
}

@Composable
internal fun phoneLabelText(label: PhoneLabel): String = when (label) {
  PhoneLabel.MOBILE -> stringResource(R.string.label_mobile)
  PhoneLabel.WORK -> stringResource(R.string.label_work)
  PhoneLabel.HOME -> stringResource(R.string.label_home)
  PhoneLabel.OTHER -> stringResource(R.string.label_other)
}

@Composable
internal fun emailLabelText(label: EmailLabel): String = when (label) {
  EmailLabel.PERSONAL -> stringResource(R.string.label_personal)
  EmailLabel.WORK -> stringResource(R.string.label_work)
  EmailLabel.OTHER -> stringResource(R.string.label_other)
}
