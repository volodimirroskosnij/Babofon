package com.babofon.app.feature.contacts

import android.app.DatePickerDialog
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneLabel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ContactEditScreen(
  onBackClick: () -> Unit,
  onSaved: () -> Unit,
  viewModel: ContactEditViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val saveErrorText = stringResource(R.string.contact_save_error)
  var showDatePicker by rememberSaveable { mutableStateOf(false) }
  var cropSourceUri by rememberSaveable { mutableStateOf<String?>(null) }
  var cropSourceFromPicker by rememberSaveable { mutableStateOf(false) }
  var originalPickedPhotoUri by rememberSaveable { mutableStateOf<String?>(null) }

  LaunchedEffect(state.saveError) {
    if (state.saveError) {
      snackbarHostState.showSnackbar(saveErrorText)
      viewModel.clearSaveError()
    }
  }

  val photoPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia(),
  ) { uri ->
    if (uri != null) {
      cropSourceUri = uri.toString()
      cropSourceFromPicker = true
    }
  }

  cropSourceUri?.let { pendingCropUri ->
    ContactPhotoCropDialog(
      sourceUri = Uri.parse(pendingCropUri),
      onDismiss = {
        cropSourceUri = null
        cropSourceFromPicker = false
      },
      onCropped = { croppedUri ->
        if (cropSourceFromPicker) {
          originalPickedPhotoUri = pendingCropUri
        }
        cropSourceUri = null
        cropSourceFromPicker = false
        viewModel.onPhotoPicked(croppedUri.toString())
      },
    )
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          Text(
            stringResource(
              if (state.isEditMode) R.string.contact_edit_title else R.string.contact_create_title,
            ),
          )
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
          if (!state.isMissingContact) {
            TextButton(
              onClick = { viewModel.save(onSaved) },
              enabled = !state.isLoading && !state.isSaving,
            ) {
              if (state.isSaving) {
                CircularProgressIndicator(
                  modifier = Modifier.size(18.dp),
                  strokeWidth = 2.dp,
                )
              } else {
                Text(stringResource(R.string.contact_save))
              }
            }
          }
        },
      )
    },
  ) { innerPadding ->
    if (state.isLoading) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator()
      }
    } else if (state.isMissingContact) {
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
    } else {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .consumeWindowInsets(innerPadding)
          .imePadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth(),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val previewName = listOf(state.firstName, state.lastName).filter { it.isNotBlank() }.joinToString(" ")
          ContactAvatar(
            displayName = previewName.ifEmpty { "+" },
            photoUri = state.photoUri,
            size = 88.dp,
            modifier = if (!state.photoUri.isNullOrBlank()) {
              Modifier.clickable {
                cropSourceFromPicker = false
                cropSourceUri = originalPickedPhotoUri ?: state.photoUri
              }
            } else {
              Modifier
            },
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
          ) {
            OutlinedButton(
              onClick = {
                runCatching {
                  photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                  )
                }
              },
            ) {
              Icon(
                painter = painterResource(R.drawable.ic_photo_camera),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(
                text = stringResource(R.string.contact_photo_pick),
                maxLines = 1,
                softWrap = false,
              )
            }
            if (!state.photoUri.isNullOrBlank()) {
              OutlinedButton(
                onClick = {
                  cropSourceFromPicker = false
                  cropSourceUri = originalPickedPhotoUri ?: state.photoUri
                },
              ) {
                Text(
                  text = stringResource(R.string.contact_photo_recrop),
                  maxLines = 1,
                  softWrap = false,
                )
              }
              TextButton(
                onClick = {
                  originalPickedPhotoUri = null
                  viewModel.onPhotoRemoved()
                },
              ) {
                Text(
                  text = stringResource(R.string.contact_photo_remove),
                  maxLines = 1,
                  softWrap = false,
                )
              }
            }
          }
        }

        if (!state.isEditMode && state.availableAccounts.isNotEmpty()) {
          Text(
            text = stringResource(R.string.contact_account_label),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
          )
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            state.availableAccounts.forEach { account ->
              val selected = account == state.selectedAccount
              val label = account.accountName ?: stringResource(R.string.contact_account_device)
              FilterChip(
                selected = selected,
                onClick = { viewModel.onAccountSelected(account) },
                label = { Text(label) },
              )
            }
          }
        }

        if (state.validationError) {
          Text(
            text = stringResource(R.string.contact_error_empty),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        OutlinedTextField(
          value = state.firstName,
          onValueChange = viewModel::onFirstNameChange,
          label = { Text(stringResource(R.string.contact_first_name)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
          value = state.lastName,
          onValueChange = viewModel::onLastNameChange,
          label = { Text(stringResource(R.string.contact_last_name)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )

        Text(
          text = stringResource(R.string.contact_section_phones),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )

        state.phones.forEachIndexed { index, phone ->
          key(phone.id) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                OutlinedTextField(
                  value = phone.number,
                  onValueChange = { viewModel.onPhoneChange(index, it) },
                  label = { Text(stringResource(R.string.contact_phone_hint)) },
                  singleLine = true,
                  keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                  modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { viewModel.removePhoneRow(index) }) {
                  Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.action_remove),
                  )
                }
              }
              Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                PhoneLabel.values().forEach { label ->
                  FilterChip(
                    selected = phone.label == label,
                    onClick = { viewModel.onPhoneLabelChange(index, label) },
                    label = { Text(phoneLabelTitle(label)) },
                  )
                }
              }
            }
          }
        }

        TextButton(onClick = viewModel::addPhoneRow) {
          Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.contact_add_phone))
        }

        Text(
          text = stringResource(R.string.contact_section_emails),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )

        state.emails.forEachIndexed { index, email ->
          key(email.id) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                OutlinedTextField(
                  value = email.address,
                  onValueChange = { viewModel.onEmailChange(index, it) },
                  label = { Text(stringResource(R.string.contact_email_hint)) },
                  singleLine = true,
                  keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                  modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { viewModel.removeEmailRow(index) }) {
                  Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.action_remove),
                  )
                }
              }
              Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                EmailLabel.values().forEach { label ->
                  FilterChip(
                    selected = email.label == label,
                    onClick = { viewModel.onEmailLabelChange(index, label) },
                    label = { Text(emailLabelTitle(label)) },
                  )
                }
              }
            }
          }
        }

        TextButton(onClick = viewModel::addEmailRow) {
          Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.contact_add_email))
        }

        OutlinedTextField(
          value = state.address,
          onValueChange = viewModel::onAddressChange,
          label = { Text(stringResource(R.string.contact_address_hint)) },
          modifier = Modifier.fillMaxWidth(),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedTextField(
            value = state.birthday,
            onValueChange = viewModel::onBirthdayChange,
            label = { Text(stringResource(R.string.contact_birthday_hint)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          IconButton(onClick = { showDatePicker = true }) {
            Icon(
              painter = painterResource(R.drawable.ic_calendar_month),
              contentDescription = stringResource(R.string.contact_birthday_pick),
            )
          }
        }

        OutlinedTextField(
          value = state.note,
          onValueChange = viewModel::onNoteChange,
          label = { Text(stringResource(R.string.contact_note_hint)) },
          minLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(24.dp))
      }
    }
  }

  if (showDatePicker) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
      val cal = Calendar.getInstance()
      if (state.birthday.isNotBlank()) {
        runCatching {
          SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            isLenient = false
          }.parse(state.birthday.trim())
        }.getOrNull()?.let { cal.time = it }
      }
      val dialog = DatePickerDialog(
        context,
        { _, year, month, dayOfMonth ->
          viewModel.onBirthdayChange(
            String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, dayOfMonth),
          )
          showDatePicker = false
        },
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH),
        cal.get(Calendar.DAY_OF_MONTH),
      ).apply {
        setOnDismissListener { showDatePicker = false }
      }
      dialog.show()
      onDispose { dialog.dismiss() }
    }
  }
}

@Composable
private fun phoneLabelTitle(label: PhoneLabel): String = when (label) {
  PhoneLabel.MOBILE -> stringResource(R.string.label_mobile)
  PhoneLabel.WORK -> stringResource(R.string.label_work)
  PhoneLabel.HOME -> stringResource(R.string.label_home)
  PhoneLabel.OTHER -> stringResource(R.string.label_other)
}

@Composable
private fun emailLabelTitle(label: EmailLabel): String = when (label) {
  EmailLabel.PERSONAL -> stringResource(R.string.label_personal)
  EmailLabel.WORK -> stringResource(R.string.label_work)
  EmailLabel.OTHER -> stringResource(R.string.label_other)
}
