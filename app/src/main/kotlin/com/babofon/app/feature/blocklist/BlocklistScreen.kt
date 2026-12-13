package com.babofon.app.feature.blocklist

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.data.blocklist.BlockActionResult

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlocklistScreen(
  onBackClick: () -> Unit,
  viewModel: BlocklistViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var showAddDialog by rememberSaveable { mutableStateOf(false) }
  var numberInput by rememberSaveable { mutableStateOf("") }

  val roleLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult(),
  ) {
    viewModel.refreshCapability()
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshCapability()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(viewModel) {
    viewModel.events.collect { result ->
      when (result) {
        BlockActionResult.EmergencyBlocked ->
          snackbarHostState.showSnackbar(context.getString(R.string.blocklist_emergency_error))
        BlockActionResult.RoleRequired ->
          snackbarHostState.showSnackbar(context.getString(R.string.blocklist_role_needed))
        is BlockActionResult.Error ->
          snackbarHostState.showSnackbar(result.message)
        is BlockActionResult.Success -> {
          val msg = if (result.count > 0) {
            context.getString(R.string.blocklist_blocked_count, result.count)
          } else {
            context.getString(R.string.blocklist_none_added)
          }
          snackbarHostState.showSnackbar(msg)
        }
      }
    }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.blocklist_title)) },
        navigationIcon = {
          IconButton(onClick = onBackClick) {
            Icon(
              painter = painterResource(R.drawable.ic_arrow_back),
              contentDescription = stringResource(R.string.action_back),
            )
          }
        },
      )
    },
    floatingActionButton = {
      if (uiState.canManage) {
        FloatingActionButton(onClick = { showAddDialog = true }) {
          Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = stringResource(R.string.blocklist_add),
          )
        }
      }
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      if (!uiState.isChecking && !uiState.canManage) {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = stringResource(R.string.blocklist_role_needed),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Button(
              onClick = {
                viewModel.dialerRoleIntent()?.let { runCatching { roleLauncher.launch(it) } }
              },
            ) {
              Text(stringResource(R.string.onboarding_role_set))
            }
          }
        }
      }

      if (uiState.items.isEmpty() && uiState.canManage) {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = stringResource(R.string.blocklist_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else if (uiState.items.isNotEmpty()) {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(uiState.items, key = { it.id }) { item ->
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  painter = painterResource(R.drawable.ic_block),
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = item.formattedNumber,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                  )
                  if (item.originalNumber != item.formattedNumber && item.originalNumber.isNotBlank()) {
                    Text(
                      text = item.originalNumber,
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
                IconButton(onClick = { viewModel.unblock(item) }) {
                  Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.blocklist_unblock),
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  if (showAddDialog) {
    AlertDialog(
      onDismissRequest = {
        showAddDialog = false
        numberInput = ""
      },
      title = { Text(stringResource(R.string.blocklist_add)) },
      text = {
        OutlinedTextField(
          value = numberInput,
          onValueChange = { numberInput = it },
          label = { Text(stringResource(R.string.blocklist_number_hint)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.addNumber(numberInput)
            numberInput = ""
            showAddDialog = false
          },
          enabled = numberInput.isNotBlank(),
        ) {
          Text(stringResource(R.string.blocklist_block))
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            showAddDialog = false
            numberInput = ""
          },
        ) {
          Text(stringResource(R.string.contact_cancel))
        }
      },
    )
  }
}
