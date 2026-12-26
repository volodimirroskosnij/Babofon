package com.babofon.app.feature.settings

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.common.findActivity
import com.babofon.app.core.designsystem.WhatsNewDialog
import com.babofon.app.core.model.AppLanguage
import com.babofon.app.core.model.DefaultSimPreference
import com.babofon.app.ui.theme.BabofonBrandLogo
import com.babofon.app.ui.theme.ThemePackRegistry

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  onBackClick: () -> Unit,
  onOpenCustomization: () -> Unit,
  onOpenInterfaceEditor: () -> Unit,
  onOpenBlocklist: () -> Unit,
  onOpenBackup: () -> Unit,
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val settings by viewModel.userSettings.collectAsStateWithLifecycle()
  val remotePacks by viewModel.remotePacks.collectAsStateWithLifecycle()
  val permissions by viewModel.permissions.collectAsStateWithLifecycle()
  val language by viewModel.currentLanguage.collectAsStateWithLifecycle()
  val hasCameraPermission by viewModel.hasCameraPermission.collectAsStateWithLifecycle()
  val powerButtonEndsCallEnabled by viewModel.powerButtonEndsCallEnabled.collectAsStateWithLifecycle()
  val contactAccountOptions by viewModel.contactAccountOptions.collectAsStateWithLifecycle()
  val isLoadingContactAccounts by viewModel.isLoadingContactAccounts.collectAsStateWithLifecycle()
  val updateState by viewModel.updateState.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current

  var pendingInstallPromptNote by rememberSaveable { mutableStateOf(false) }
  var showContactAccountsDialog by rememberSaveable { mutableStateOf(false) }

  val cameraPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    viewModel.onCameraPermissionResult(granted)
  }

  val onToggleCameraFlashBlock: (Boolean) -> Unit = { wantEnabled ->
    if (!wantEnabled) {
      viewModel.setCameraFlashBlockEnabled(false)
    } else if (hasCameraPermission) {
      viewModel.setCameraFlashBlockEnabled(true)
    } else {
      cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }
  }

  val handleApkInstall: (Uri) -> Unit = { apkUri ->
    if (!viewModel.canRequestPackageInstalls()) {
      pendingInstallPromptNote = true
      runCatching { context.startActivity(viewModel.unknownSourcesIntent()) }
    } else {
      pendingInstallPromptNote = false
      runCatching { context.startActivity(viewModel.installApkIntent(apkUri)) }
    }
  }

  val recreateForLocale: () -> Unit = {
    context.findActivity()?.recreate()
  }

  val roleLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult(),
  ) {
    viewModel.refreshSystemStatus()
  }

  LaunchedEffect(viewModel) {
    viewModel.apkReadyToInstallEvents.collect { apkUri ->
      handleApkInstall(apkUri)
    }
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshSystemStatus()
        if (pendingInstallPromptNote && viewModel.canRequestPackageInstalls()) {
          pendingInstallPromptNote = false
        }
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.settings_title)) },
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
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
        ),
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(18.dp))
          .clickable(onClick = onOpenCustomization),
      ) {
        Row(
          modifier = Modifier.padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          BabofonBrandLogo(size = 44.dp)
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val activePackTitle = ThemePackRegistry.resolveActivePackTitle(
              themePackId = settings.themePackId,
              remotePacks = remotePacks,
              defaultTitle = stringResource(R.string.theme_pack_default_title),
              isUkrainian = updateState.isUkrainian,
            )
            Text(
              text = stringResource(R.string.customization_title),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = stringResource(R.string.customization_active_pack, activePackTitle),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Medium,
            )
            Text(
              text = stringResource(R.string.customization_entry_desc),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        ),
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(18.dp))
          .clickable(onClick = onOpenInterfaceEditor),
      ) {
        Row(
          modifier = Modifier.padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(44.dp),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_edit),
              contentDescription = null,
              modifier = Modifier.padding(10.dp),
            )
          }
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = stringResource(R.string.interface_editor_title),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = stringResource(R.string.interface_editor_entry_desc),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      SectionHeader(stringResource(R.string.settings_appearance))

      SettingsCard {
        Text(
          text = stringResource(R.string.settings_language),
          style = MaterialTheme.typography.titleSmall,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = language == AppLanguage.SYSTEM,
            onClick = { viewModel.setLanguage(AppLanguage.SYSTEM, recreateForLocale) },
            label = { Text(stringResource(R.string.lang_system)) },
          )
          FilterChip(
            selected = language == AppLanguage.ENGLISH,
            onClick = { viewModel.setLanguage(AppLanguage.ENGLISH, recreateForLocale) },
            label = { Text(stringResource(R.string.lang_en)) },
          )
          FilterChip(
            selected = language == AppLanguage.UKRAINIAN,
            onClick = { viewModel.setLanguage(AppLanguage.UKRAINIAN, recreateForLocale) },
            label = { Text(stringResource(R.string.lang_uk)) },
          )
        }
      }

      SettingsCard {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { viewModel.setEnlargedContactPhoto(!settings.enlargedContactPhoto) }
            .padding(vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text = stringResource(R.string.settings_enlarged_photo_title),
              style = MaterialTheme.typography.titleSmall,
            )
            Text(
              text = stringResource(R.string.settings_enlarged_photo_desc),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = settings.enlargedContactPhoto,
            onCheckedChange = viewModel::setEnlargedContactPhoto,
          )
        }
      }

      SectionHeader(stringResource(R.string.settings_contacts_section))

      ContactAccountsSettingsCard(
        filter = settings.contactAccountFilter,
        options = contactAccountOptions,
        onOpenPicker = {
          viewModel.refreshContactAccounts()
          showContactAccountsDialog = true
        },
      )

      SectionHeader(stringResource(R.string.settings_sim_section))

      SettingsCard {
        Text(
          text = stringResource(R.string.settings_default_sim),
          style = MaterialTheme.typography.titleSmall,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = settings.defaultSim == DefaultSimPreference.ASK,
            onClick = { viewModel.setDefaultSim(DefaultSimPreference.ASK) },
            label = { Text(stringResource(R.string.sim_ask)) },
          )
          FilterChip(
            selected = settings.defaultSim == DefaultSimPreference.SIM_1,
            onClick = { viewModel.setDefaultSim(DefaultSimPreference.SIM_1) },
            label = { Text(stringResource(R.string.sim_1)) },
          )
          FilterChip(
            selected = settings.defaultSim == DefaultSimPreference.SIM_2,
            onClick = { viewModel.setDefaultSim(DefaultSimPreference.SIM_2) },
            label = { Text(stringResource(R.string.sim_2)) },
          )
        }
      }

      SectionHeader(stringResource(R.string.settings_calls_section))

      SettingsCard {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { viewModel.setSilentUnknownCallersEnabled(!settings.silentUnknownCallersEnabled) }
            .padding(vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text = stringResource(R.string.settings_silent_unknown_title),
              style = MaterialTheme.typography.titleSmall,
            )
            Text(
              text = stringResource(R.string.settings_silent_unknown_desc),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = settings.silentUnknownCallersEnabled,
            onCheckedChange = viewModel::setSilentUnknownCallersEnabled,
          )
        }
      }

      SettingsCard {
        val cameraFlashActive = settings.cameraFlashBlockEnabled && hasCameraPermission
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onToggleCameraFlashBlock(!cameraFlashActive) }
            .padding(vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text = stringResource(R.string.settings_camera_flash_block_title),
              style = MaterialTheme.typography.titleSmall,
            )
            Text(
              text = stringResource(R.string.settings_camera_flash_block_desc),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = cameraFlashActive,
            onCheckedChange = onToggleCameraFlashBlock,
          )
        }
      }

      if (powerButtonEndsCallEnabled) {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
          ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                painter = painterResource(R.drawable.ic_warning),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp),
              )
              Text(
                text = stringResource(R.string.settings_power_ends_call_warning_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
            }
            Text(
              text = stringResource(R.string.settings_power_ends_call_warning_desc),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onErrorContainer,
            )
            OutlinedButton(
              onClick = { runCatching { context.startActivity(viewModel.accessibilitySettingsIntent()) } },
            ) {
              Text(stringResource(R.string.settings_power_ends_call_open_btn))
            }
          }
        }
      }

      SectionHeader(stringResource(R.string.nav_messages))

      SettingsCard {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { viewModel.setSmsComposeWarningEnabled(!settings.smsComposeWarningEnabled) }
            .padding(vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text = stringResource(R.string.settings_sms_warning_title),
              style = MaterialTheme.typography.titleSmall,
            )
            Text(
              text = stringResource(R.string.settings_sms_warning_desc),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = settings.smsComposeWarningEnabled,
            onCheckedChange = viewModel::setSmsComposeWarningEnabled,
          )
        }
      }

      SectionHeader(stringResource(R.string.settings_roles_section))

      SettingsCard {
        RoleStatusRow(
          label = stringResource(R.string.onboarding_role_dialer),
          active = permissions.isDefaultDialer,
          onClick = { viewModel.prepareDialerRoleIntent { runCatching { roleLauncher.launch(it) } } },
        )
        RoleStatusRow(
          label = stringResource(R.string.onboarding_role_sms),
          active = permissions.isDefaultSms,
          onClick = { viewModel.prepareSmsRoleIntent { runCatching { roleLauncher.launch(it) } } },
        )
      }

      SectionHeader(stringResource(R.string.settings_diagnostics))

      Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ),
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(16.dp))
          .clickable(onClick = onOpenBlocklist),
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Text(
            text = stringResource(R.string.blocklist_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
          )
          Text(
            text = stringResource(R.string.blocklist_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ),
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(16.dp))
          .clickable(onClick = onOpenBackup),
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Text(
            text = stringResource(R.string.backup_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
          )
          Text(
            text = stringResource(R.string.backup_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      SectionHeader(stringResource(R.string.settings_updates_section))

      SettingsUpdatesCard(
        updateState = updateState,
        repositoryUrl = viewModel.repositoryUrl,
        onCheckUpdates = viewModel::checkGitHubUpdates,
        onSyncResources = viewModel::syncResourcesFromGitHub,
        onInstallCachedApk = handleApkInstall,
      )

      SectionHeader(stringResource(R.string.settings_diagnostics_section))

      SettingsDiagnosticsCard(
        onBuildDiagnosticsReport = viewModel::buildDiagnosticsReport,
      )

      Spacer(Modifier.height(12.dp))
    }
  }

  val release = updateState.availableRelease
  if (release != null) {
    GitHubReleaseUpdateDialog(
      release = release,
      updateState = updateState,
      pendingInstallPromptNote = pendingInstallPromptNote,
      onDownload = viewModel::downloadAvailableApk,
      onInstall = handleApkInstall,
      onDismiss = {
        pendingInstallPromptNote = false
        viewModel.dismissReleaseDialog()
      },
    )
  }

  val customizationSummary = updateState.customizationUpdateSummary
  if (customizationSummary != null) {
    WhatsNewDialog(
      title = stringResource(R.string.customization_whats_new_title),
      summary = customizationSummary,
      onDismiss = viewModel::dismissCustomizationUpdateDialog,
    )
  }

  if (showContactAccountsDialog) {
    ContactAccountsPickerDialog(
      initialFilter = settings.contactAccountFilter,
      options = contactAccountOptions,
      isLoadingOptions = isLoadingContactAccounts,
      onSave = viewModel::setContactAccountFilter,
      onDismiss = { showContactAccountsDialog = false },
    )
  }
}

@Composable
private fun SectionHeader(title: String) {
  Text(
    text = title,
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.primary,
    fontWeight = FontWeight.SemiBold,
  )
}

@Composable
internal fun SettingsCard(content: @Composable () -> Unit) {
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
      content()
    }
  }
}

@Composable
private fun RoleStatusRow(
  label: String,
  active: Boolean,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .clickable(onClick = onClick)
      .padding(vertical = 8.dp, horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    if (active) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = stringResource(R.string.onboarding_role_active),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          softWrap = false,
        )
        Text(
          text = stringResource(R.string.onboarding_role_switch),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          softWrap = false,
        )
      }
    } else {
      Text(
        text = stringResource(R.string.onboarding_role_set),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}
