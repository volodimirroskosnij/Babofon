package com.babofon.app.feature.settings

import android.app.Activity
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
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

  LaunchedEffect(uiState.restoreSummary?.localeNeedsRecreate) {
    if (uiState.restoreSummary?.localeNeedsRecreate == true) {
      viewModel.consumeLocaleRecreate()
      (context as? Activity)?.recreate()
    }
  }

  val createBackupLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/zip"),
  ) { uri ->
    if (uri != null) viewModel.exportBackup(uri)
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

      if (!uiState.isDefaultSms) {
        Surface(
          onClick = {
            viewModel.smsRoleIntent()?.let { runCatching { roleLauncher.launch(it) } }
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
        onClick = {
          val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
          runCatching { createBackupLauncher.launch("backup_$stamp.zip") }
        },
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
          Text(
            text = stringResource(
              R.string.backup_export_done,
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
}
