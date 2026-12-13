package com.babofon.app.feature.onboarding

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.ui.theme.BabofonBrandLogo

@Composable
fun OnboardingScreen(
  onPermissionsReady: () -> Unit,
  viewModel: OnboardingViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var hasAttemptedGrant by rememberSaveable { mutableStateOf(false) }

  val permissionsLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestMultiplePermissions(),
  ) {
    hasAttemptedGrant = true
    viewModel.refresh()
  }

  val roleOrSettingsLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult(),
  ) {
    viewModel.refresh()
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  Scaffold(
    bottomBar = {
      Surface(tonalElevation = 2.dp) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (!state.coreGranted) {
            Text(
              text = stringResource(R.string.onboarding_waiting_hint),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
            if (hasAttemptedGrant) {
              Text(
                text = stringResource(R.string.onboarding_denied_settings_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          Button(
            onClick = onPermissionsReady,
            enabled = state.coreGranted,
            modifier = Modifier
              .fillMaxWidth()
              .height(52.dp),
          ) {
            Text(stringResource(R.string.onboarding_continue))
          }
        }
      }
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        BabofonBrandLogo(size = 52.dp)
        Text(
          text = stringResource(R.string.onboarding_title),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.weight(1f),
        )
      }
      Text(
        text = stringResource(R.string.onboarding_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      StatusBanner(coreGranted = state.coreGranted, allGranted = state.allRuntimeGranted)

      PermissionItemCard(
        title = stringResource(R.string.perm_contacts_title),
        description = stringResource(R.string.perm_contacts_desc),
        granted = state.contactsGranted,
      )
      PermissionItemCard(
        title = stringResource(R.string.perm_phone_title),
        description = stringResource(R.string.perm_phone_desc),
        granted = state.phoneAndCallLogGranted,
      )
      PermissionItemCard(
        title = stringResource(R.string.perm_sms_title),
        description = stringResource(R.string.perm_sms_desc),
        granted = state.smsGranted,
      )
      PermissionItemCard(
        title = stringResource(R.string.perm_notifications_title),
        description = stringResource(R.string.perm_notifications_desc),
        granted = state.notificationsGranted,
      )
      PermissionItemCard(
        title = stringResource(R.string.perm_bluetooth_title),
        description = stringResource(R.string.perm_bluetooth_desc),
        granted = state.bluetoothGranted,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Button(
          onClick = {
            hasAttemptedGrant = true
            runCatching { permissionsLauncher.launch(viewModel.requiredPermissions) }
          },
          modifier = Modifier.weight(1f),
        ) {
          Text(stringResource(R.string.onboarding_grant_permissions))
        }
        OutlinedButton(
          onClick = {
            runCatching { context.startActivity(viewModel.appSettingsIntent()) }
          },
        ) {
          Text(stringResource(R.string.onboarding_open_settings))
        }
      }

      Spacer(Modifier.height(4.dp))
      Text(
        text = stringResource(R.string.onboarding_roles_title),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = stringResource(R.string.onboarding_roles_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      RoleRowCard(
        title = stringResource(R.string.onboarding_role_dialer),
        active = state.isDefaultDialer,
        onRequest = {
          viewModel.prepareDialerRoleIntent { runCatching { roleOrSettingsLauncher.launch(it) } }
        },
      )
      RoleRowCard(
        title = stringResource(R.string.onboarding_role_sms),
        active = state.isDefaultSms,
        onRequest = {
          viewModel.prepareSmsRoleIntent { runCatching { roleOrSettingsLauncher.launch(it) } }
        },
      )
    }
  }
}

@Composable
private fun StatusBanner(coreGranted: Boolean, allGranted: Boolean) {
  val containerColor = when {
    allGranted -> MaterialTheme.colorScheme.primaryContainer
    coreGranted -> MaterialTheme.colorScheme.secondaryContainer
    else -> MaterialTheme.colorScheme.errorContainer
  }
  val contentColor = when {
    allGranted -> MaterialTheme.colorScheme.onPrimaryContainer
    coreGranted -> MaterialTheme.colorScheme.onSecondaryContainer
    else -> MaterialTheme.colorScheme.onErrorContainer
  }
  val labelRes = when {
    allGranted -> R.string.onboarding_permissions_granted
    coreGranted -> R.string.onboarding_permissions_partial
    else -> R.string.onboarding_permissions_missing
  }
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = containerColor,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        painter = painterResource(if (coreGranted) R.drawable.ic_check_circle else R.drawable.ic_warning),
        contentDescription = stringResource(labelRes),
        tint = contentColor,
      )
      Text(
        text = stringResource(labelRes),
        style = MaterialTheme.typography.labelLarge,
        color = contentColor,
      )
    }
  }
}

@Composable
private fun PermissionItemCard(
  title: String,
  description: String,
  granted: Boolean,
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        Text(
          text = description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        painter = painterResource(if (granted) R.drawable.ic_check_circle else R.drawable.ic_warning),
        contentDescription = stringResource(
          if (granted) R.string.onboarding_permissions_granted else R.string.onboarding_permissions_missing,
        ),
        tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}

@Composable
private fun RoleRowCard(
  title: String,
  active: Boolean,
  onRequest: () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .clickable(onClick = onRequest)
        .padding(horizontal = 14.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
      if (active) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = stringResource(R.string.onboarding_role_active),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
          )
          Text(
            text = stringResource(R.string.onboarding_role_switch),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      } else {
        Text(
          text = stringResource(R.string.onboarding_role_set),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}
