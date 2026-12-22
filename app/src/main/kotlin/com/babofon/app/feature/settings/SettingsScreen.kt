package com.babofon.app.feature.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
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
  onOpenBlocklist: () -> Unit,
  onOpenBackup: () -> Unit,
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val settings by viewModel.userSettings.collectAsStateWithLifecycle()
  val remotePacks by viewModel.remotePacks.collectAsStateWithLifecycle()
  val permissions by viewModel.permissions.collectAsStateWithLifecycle()
  val language by viewModel.currentLanguage.collectAsStateWithLifecycle()
  val updateState by viewModel.updateState.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current

  var pendingInstallPromptNote by rememberSaveable { mutableStateOf(false) }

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

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshSystemStatus()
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

      SettingsCard {
        Text(
          text = stringResource(R.string.github_installed_version, updateState.installedVersion),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable {
              runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(viewModel.repositoryUrl)))
              }
            },
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text = stringResource(R.string.github_repo_link_label),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = viewModel.repositoryUrl,
              style = MaterialTheme.typography.bodyMedium.copy(
                textDecoration = TextDecoration.Underline,
              ),
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
            onClick = viewModel::checkGitHubUpdates,
            enabled = !updateState.isCheckingRelease && !updateState.isDownloadingApk,
            modifier = Modifier.fillMaxWidth(),
          ) {
            if (updateState.isCheckingRelease) {
              CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
              )
              Spacer(Modifier.width(6.dp))
            }
            Text(
              text = stringResource(
                if (updateState.isCheckingRelease) R.string.github_checking_updates else R.string.github_check_updates_btn,
              ),
              maxLines = 1,
              softWrap = false,
            )
          }
          val readyCachedUri = updateState.readyApkUri
          if (readyCachedUri != null && updateState.availableRelease == null) {
            Button(
              onClick = { handleApkInstall(readyCachedUri) },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(
                text = stringResource(R.string.github_update_install_btn),
                maxLines = 1,
                softWrap = false,
              )
            }
          }
          OutlinedButton(
            onClick = viewModel::syncResourcesFromGitHub,
            enabled = !updateState.isSyncingResources,
            modifier = Modifier.fillMaxWidth(),
          ) {
            if (updateState.isSyncingResources) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              Spacer(Modifier.width(6.dp))
            }
            Text(
              text = stringResource(
                if (updateState.isSyncingResources) R.string.github_resources_syncing else R.string.github_resources_sync_btn,
              ),
              maxLines = 1,
              softWrap = false,
            )
          }
        }

        val statusMessage = when (updateState.statusCode) {
          "IN_PROGRESS" -> stringResource(R.string.github_in_progress)
          "UPDATE_AVAILABLE" -> stringResource(R.string.github_update_available, updateState.statusArg.orEmpty())
          "ERROR" -> stringResource(R.string.github_error_prefix, updateState.statusArg.orEmpty())
          else -> null
        }
        if (statusMessage != null) {
          Text(
            text = statusMessage,
            style = MaterialTheme.typography.bodySmall,
            color = if (updateState.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
          )
        }
      }

      Spacer(Modifier.height(12.dp))
    }
  }

  val release = updateState.availableRelease
  if (release != null) {
    AlertDialog(
      onDismissRequest = {
        if (!updateState.isDownloadingApk) {
          pendingInstallPromptNote = false
          viewModel.dismissReleaseDialog()
        }
      },
      title = { Text(stringResource(R.string.github_update_dialog_title, release.versionName)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            text = stringResource(R.string.github_update_confirm_message, release.versionName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (release.apkDownloadUrl == null) {
            Text(
              text = stringResource(R.string.github_update_no_apk),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
          if (updateState.isDownloadingApk) {
            val pct = (updateState.downloadProgress * 100f).toInt().coerceIn(0, 100)
            LinearProgressIndicator(
              progress = updateState.downloadProgress,
              modifier = Modifier.fillMaxWidth(),
            )
            Text(
              text = stringResource(R.string.github_update_downloading, pct),
              style = MaterialTheme.typography.labelMedium,
            )
          }
          if (pendingInstallPromptNote) {
            Text(
              text = stringResource(R.string.github_update_unknown_sources_needed),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          if (updateState.isError && updateState.statusCode == "ERROR" && !updateState.statusArg.isNullOrBlank()) {
            Text(
              text = stringResource(R.string.github_error_prefix, updateState.statusArg.orEmpty()),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
      },
      confirmButton = {
        val readyUri = updateState.readyApkUri
        when {
          readyUri != null -> TextButton(
            onClick = { handleApkInstall(readyUri) },
          ) {
            Text(stringResource(R.string.github_update_install_btn))
          }
          release.apkDownloadUrl != null -> TextButton(
            enabled = !updateState.isDownloadingApk,
            onClick = { viewModel.downloadAvailableApk(handleApkInstall) },
          ) {
            Text(stringResource(R.string.github_update_download_btn))
          }
        }
      },
      dismissButton = {
        TextButton(
          enabled = !updateState.isDownloadingApk,
          onClick = {
            pendingInstallPromptNote = false
            viewModel.dismissReleaseDialog()
          },
        ) {
          Text(stringResource(R.string.contact_cancel))
        }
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
private fun SettingsCard(content: @Composable () -> Unit) {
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
