package com.babofon.app.feature.settings

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.common.findActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(
  onBackClick: () -> Unit,
  viewModel: BackupViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var pendingRestoreUriString by rememberSaveable { mutableStateOf<String?>(null) }
  var showExportPasswordDialog by remember { mutableStateOf(false) }
  // Non-secret flag persisted across process death so encrypted export never silently downgrades.
  var pendingExportRequiresEncryption by rememberSaveable { mutableStateOf(false) }

  LaunchedEffect(uiState.restoreSummary?.localeNeedsRecreate) {
    if (uiState.restoreSummary?.localeNeedsRecreate == true) {
      viewModel.consumeLocaleRecreate()
      context.findActivity()?.recreate()
    }
  }

  val createBackupLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/zip"),
  ) { uri ->
    val requiresEnc = pendingExportRequiresEncryption
    pendingExportRequiresEncryption = false
    if (uri != null) {
      viewModel.exportBackup(uri, requireEncryption = requiresEnc)
    } else {
      viewModel.clearStagedExportPassword()
    }
  }

  val openBackupLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) pendingRestoreUriString = uri.toString()
  }

  val roleLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult(),
  ) {
    viewModel.refreshRoleStatus()
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshRoleStatus()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  BackHandler(enabled = uiState.isBusy) {}

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.backup_title)) },
        navigationIcon = {
          IconButton(onClick = onBackClick, enabled = !uiState.isBusy) {
            Icon(
              painter = painterResource(R.drawable.ic_arrow_back),
              contentDescription = stringResource(R.string.action_back),
            )
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = stringResource(R.string.backup_desc),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = stringResource(R.string.backup_unencrypted_note),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(12.dp),
        )
      }

      if (!uiState.isDefaultSms) {
        Surface(
          onClick = {
            runCatching { roleLauncher.launch(viewModel.smsRoleIntent()) }
          },
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = stringResource(R.string.backup_sms_role_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(12.dp),
          )
        }
      }

      Button(
        onClick = { showExportPasswordDialog = true },
        enabled = !uiState.isBusy,
        modifier = Modifier
          .fillMaxWidth()
          .height(52.dp),
      ) {
        Icon(painter = painterResource(R.drawable.ic_backup), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.backup_export_btn))
      }

      OutlinedButton(
        onClick = {
          runCatching { openBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }
        },
        enabled = !uiState.isBusy,
        modifier = Modifier
          .fillMaxWidth()
          .height(52.dp),
      ) {
        Icon(painter = painterResource(R.drawable.ic_restore), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.backup_restore_btn))
      }

      if (uiState.isBusy) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(modifier = Modifier.size(22.dp))
          Text(
            text = stringResource(
              if (uiState.isExporting) R.string.backup_exporting else R.string.backup_restoring,
            ),
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }

      uiState.exportSummary?.let { s ->
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          val msgRes = if (s.isEncrypted) R.string.backup_export_encrypted_done else R.string.backup_export_done
          Text(
            text = stringResource(
              msgRes,
              s.contactsCount,
              s.smsCount,
              s.callsCount,
              s.blockedCount,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(14.dp),
          )
        }
      }

      uiState.restoreSummary?.let { s ->
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = stringResource(
              R.string.backup_restore_done,
              s.contactsAdded,
              s.smsAdded,
              s.callsAdded,
              s.blockedAdded,
              s.duplicatesSkipped,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(14.dp),
          )
        }
      }

      if (uiState.exportPasswordInterrupted) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.errorContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = stringResource(R.string.backup_password_interrupted),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(14.dp),
          )
        }
      }

      uiState.errorMessage?.let { err ->
        val displayErr = err.ifBlank { stringResource(R.string.backup_error_unknown) }
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.errorContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = stringResource(R.string.backup_error, displayErr),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(14.dp),
          )
        }
      }
    }
  }

  if (showExportPasswordDialog) {
    ExportPasswordDialog(
      onDismiss = { showExportPasswordDialog = false },
      onProceed = { chosenPassword ->
        showExportPasswordDialog = false
        val encrypt = chosenPassword != null && chosenPassword.isNotEmpty()
        viewModel.stageExportPassword(if (encrypt) chosenPassword else null)
        chosenPassword?.fill('\u0000')
        pendingExportRequiresEncryption = encrypt
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        val filename = if (encrypt) "backup_${stamp}_enc.zip" else "backup_$stamp.zip"
        runCatching { createBackupLauncher.launch(filename) }.onFailure {
          pendingExportRequiresEncryption = false
          viewModel.clearStagedExportPassword()
        }
      },
    )
  }

  pendingRestoreUriString?.let { uriStr ->
    val uri = Uri.parse(uriStr)
    AlertDialog(
      onDismissRequest = { pendingRestoreUriString = null },
      title = { Text(stringResource(R.string.backup_restore_confirm_title)) },
      text = { Text(stringResource(R.string.backup_restore_confirm_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            pendingRestoreUriString = null
            viewModel.restoreBackup(uri)
          },
        ) {
          Text(stringResource(R.string.backup_restore_btn))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingRestoreUriString = null }) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }

  uiState.needsRestorePasswordUri?.let { protectedUri ->
    RestorePasswordDialog(
      isBusy = uiState.isBusy,
      hasError = uiState.restorePasswordError,
      onPasswordEdited = viewModel::clearRestorePasswordError,
      onDismiss = viewModel::dismissRestorePasswordPrompt,
      onConfirm = { enteredPassword ->
        viewModel.restoreBackup(protectedUri, enteredPassword)
      },
    )
  }
}

@Composable
private fun ExportPasswordDialog(
  onDismiss: () -> Unit,
  onProceed: (CharArray?) -> Unit,
) {
  var password by remember { mutableStateOf("") }
  var confirmPassword by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }
  var validationErrorRes by remember { mutableStateOf<Int?>(null) }
  val visual = if (showPassword) VisualTransformation.None else PasswordVisualTransformation()
  val passwordKeyboardOptions = remember {
    KeyboardOptions(
      keyboardType = KeyboardType.Password,
      autoCorrectEnabled = false,
      capitalization = KeyboardCapitalization.None,
    )
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.backup_password_export_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = stringResource(R.string.backup_password_export_body),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = password,
          onValueChange = {
            password = it
            validationErrorRes = null
          },
          label = { Text(stringResource(R.string.backup_password_hint)) },
          singleLine = true,
          visualTransformation = visual,
          keyboardOptions = passwordKeyboardOptions,
          trailingIcon = {
            TextButton(onClick = { showPassword = !showPassword }) {
              Text(
                stringResource(
                  if (showPassword) R.string.backup_password_hide else R.string.backup_password_show,
                ),
              )
            }
          },
          modifier = Modifier.fillMaxWidth(),
        )
        if (password.isNotEmpty()) {
          OutlinedTextField(
            value = confirmPassword,
            onValueChange = {
              confirmPassword = it
              validationErrorRes = null
            },
            label = { Text(stringResource(R.string.backup_password_confirm_hint)) },
            singleLine = true,
            visualTransformation = visual,
            keyboardOptions = passwordKeyboardOptions,
            modifier = Modifier.fillMaxWidth(),
          )
        }
        validationErrorRes?.let { errRes ->
          Text(
            text = stringResource(errRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          when {
            password.isEmpty() -> onProceed(null)
            password.length < 8 -> validationErrorRes = R.string.backup_password_too_short
            password != confirmPassword -> validationErrorRes = R.string.backup_password_mismatch
            else -> onProceed(password.toCharArray())
          }
        },
      ) {
        Text(
          stringResource(
            if (password.isEmpty()) R.string.backup_export_without_password else R.string.backup_export_with_password,
          ),
        )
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
private fun RestorePasswordDialog(
  isBusy: Boolean,
  hasError: Boolean,
  onPasswordEdited: () -> Unit,
  onDismiss: () -> Unit,
  onConfirm: (CharArray) -> Unit,
) {
  var password by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }
  val visual = if (showPassword) VisualTransformation.None else PasswordVisualTransformation()
  val passwordKeyboardOptions = remember {
    KeyboardOptions(
      keyboardType = KeyboardType.Password,
      autoCorrectEnabled = false,
      capitalization = KeyboardCapitalization.None,
    )
  }

  AlertDialog(
    onDismissRequest = { if (!isBusy) onDismiss() },
    title = { Text(stringResource(R.string.backup_password_restore_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = stringResource(R.string.backup_password_restore_body),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = password,
          onValueChange = {
            password = it
            if (hasError) onPasswordEdited()
          },
          enabled = !isBusy,
          label = { Text(stringResource(R.string.backup_password_restore_hint)) },
          singleLine = true,
          isError = hasError,
          visualTransformation = visual,
          keyboardOptions = passwordKeyboardOptions,
          trailingIcon = {
            TextButton(enabled = !isBusy, onClick = { showPassword = !showPassword }) {
              Text(
                stringResource(
                  if (showPassword) R.string.backup_password_hide else R.string.backup_password_show,
                ),
              )
            }
          },
          modifier = Modifier.fillMaxWidth(),
        )
        if (isBusy) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
              text = stringResource(R.string.backup_restoring),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (hasError) {
          Text(
            text = stringResource(R.string.backup_password_wrong),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }
      }
    },
    confirmButton = {
      TextButton(
        enabled = password.isNotEmpty() && !isBusy,
        onClick = { onConfirm(password.toCharArray()) },
      ) {
        Text(stringResource(R.string.backup_restore_btn))
      }
    },
    dismissButton = {
      TextButton(enabled = !isBusy, onClick = onDismiss) {
        Text(stringResource(R.string.contact_cancel))
      }
    },
  )
}
