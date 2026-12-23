package com.babofon.app.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.babofon.app.R
import com.babofon.app.core.designsystem.ScrollableChangelogCard
import com.babofon.app.data.updates.GitHubReleaseInfo
import com.babofon.app.data.updates.GitHubUpdateCodec
import com.babofon.app.ui.theme.BabofonBrandLogo

@Composable
internal fun SettingsUpdatesCard(
  updateState: SettingsUpdateUiState,
  repositoryUrl: String,
  onCheckUpdates: () -> Unit,
  onSyncResources: () -> Unit,
  onInstallCachedApk: (Uri) -> Unit,
) {
  val context = LocalContext.current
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
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repositoryUrl)))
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
          text = repositoryUrl,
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
        onClick = onCheckUpdates,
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
          onClick = { onInstallCachedApk(readyCachedUri) },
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
        onClick = onSyncResources,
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
}

@Composable
internal fun SettingsDiagnosticsCard(
  onBuildDiagnosticsReport: ((String) -> Unit) -> Unit,
) {
  val context = LocalContext.current
  val shareTitle = stringResource(R.string.settings_diagnostics_share_title)
  var copiedFeedback by remember { mutableStateOf(false) }

  SettingsCard {
    Text(
      text = stringResource(R.string.settings_diagnostics_desc),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedButton(
        onClick = {
          onBuildDiagnosticsReport { report ->
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("Babofon Diagnostics", report))
            copiedFeedback = true
          }
        },
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_content_copy),
          contentDescription = null,
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text = stringResource(R.string.settings_diagnostics_copy_btn),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Button(
        onClick = {
          onBuildDiagnosticsReport { report ->
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
              type = "text/plain"
              putExtra(Intent.EXTRA_SUBJECT, shareTitle)
              putExtra(Intent.EXTRA_TEXT, report)
            }
            runCatching {
              context.startActivity(Intent.createChooser(sendIntent, shareTitle))
            }
          }
        },
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_send),
          contentDescription = null,
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text = stringResource(R.string.settings_diagnostics_share_btn),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    if (copiedFeedback) {
      Text(
        text = stringResource(R.string.settings_diagnostics_copied),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
      )
    }
  }
}

@Composable
internal fun GitHubReleaseUpdateDialog(
  release: GitHubReleaseInfo,
  updateState: SettingsUpdateUiState,
  pendingInstallPromptNote: Boolean,
  onDownload: () -> Unit,
  onInstall: (Uri) -> Unit,
  onDismiss: () -> Unit,
) {
  val conciseNotes = remember(release.changelog) {
    GitHubUpdateCodec.summarizeChangelog(release.changelog)
  }

  AlertDialog(
    onDismissRequest = {
      if (!updateState.isDownloadingApk) {
        onDismiss()
      }
    },
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        BabofonBrandLogo(size = 26.dp)
        Text(
          text = stringResource(R.string.github_update_dialog_title, release.versionName),
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.SemiBold,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = stringResource(R.string.github_update_confirm_message, release.versionName),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (conciseNotes.isNotBlank()) {
          ScrollableChangelogCard(changelogText = conciseNotes)
        }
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
            progress = { updateState.downloadProgress },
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
        readyUri != null -> Button(onClick = { onInstall(readyUri) }) {
          Text(stringResource(R.string.github_update_install_btn))
        }
        release.apkDownloadUrl != null -> Button(
          enabled = !updateState.isDownloadingApk,
          onClick = onDownload,
        ) {
          Text(stringResource(R.string.github_update_download_btn))
        }
      }
    },
    dismissButton = {
      TextButton(
        enabled = !updateState.isDownloadingApk,
        onClick = onDismiss,
      ) {
        Text(stringResource(R.string.contact_cancel))
      }
    },
  )
}
