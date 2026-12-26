package com.babofon.app.feature.onboarding

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.common.findActivity
import com.babofon.app.core.model.AppLanguage
import com.babofon.app.feature.settings.ContactAccountsPickerDialog
import com.babofon.app.feature.settings.resolveSelectedAccountsSummary
import com.babofon.app.ui.theme.BabofonBrandLogo

@Composable
fun OnboardingScreen(
  onPermissionsReady: () -> Unit,
  viewModel: OnboardingViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val currentLanguage by viewModel.currentLanguage.collectAsStateWithLifecycle()
  val contactAccountFilter by viewModel.contactAccountFilter.collectAsStateWithLifecycle()
  val contactAccountOptions by viewModel.contactAccountOptions.collectAsStateWithLifecycle()
  val isLoadingContactAccounts by viewModel.isLoadingContactAccounts.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var hasAttemptedGrant by rememberSaveable { mutableStateOf(false) }
  var showAccountsDialog by rememberSaveable { mutableStateOf(false) }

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

  val grantedCount = listOf(
    state.contactsGranted,
    state.phoneAndCallLogGranted,
    state.smsGranted,
    state.notificationsGranted,
    state.bluetoothGranted,
  ).count { it }

  Scaffold(
    topBar = {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .statusBarsPadding()
          .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        LanguageQuickSwitcher(
          selected = currentLanguage,
          onSelect = { lang ->
            viewModel.setLanguage(lang) {
              context.findActivity()?.recreate()
            }
          },
        )
      }
    },
    bottomBar = {
      Surface(color = MaterialTheme.colorScheme.background) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        ) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (!state.coreGranted) {
              Text(
                text = stringResource(R.string.onboarding_waiting_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
            }
            Button(
              onClick = onPermissionsReady,
              enabled = state.coreGranted,
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            ) {
              Text(
                text = stringResource(R.string.onboarding_continue),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
              )
            }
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
        .padding(horizontal = 20.dp, vertical = 6.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Clean centered hero
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 4.dp, bottom = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        BabofonBrandLogo(size = 64.dp)
        Spacer(Modifier.height(2.dp))
        Text(
          text = stringResource(R.string.onboarding_title),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
        )
        Text(
          text = stringResource(R.string.onboarding_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }

      // Unified Permissions Card
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.onboarding_permissions_section),
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Surface(
              shape = CircleShape,
              color = if (state.coreGranted) {
                MaterialTheme.colorScheme.primaryContainer
              } else {
                MaterialTheme.colorScheme.surfaceVariant
              },
            ) {
              Text(
                text = "$grantedCount / 5",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (state.coreGranted) {
                  MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
              )
            }
          }

          CompactPermissionRow(
            iconRes = R.drawable.ic_people,
            title = stringResource(R.string.perm_contacts_title),
            granted = state.contactsGranted,
          )
          HairlineRowDivider()
          CompactPermissionRow(
            iconRes = R.drawable.ic_call,
            title = stringResource(R.string.perm_phone_title),
            granted = state.phoneAndCallLogGranted,
          )
          HairlineRowDivider()
          CompactPermissionRow(
            iconRes = R.drawable.ic_chat_bubble_outline,
            title = stringResource(R.string.perm_sms_title),
            granted = state.smsGranted,
          )
          HairlineRowDivider()
          CompactPermissionRow(
            iconRes = R.drawable.ic_notif_call,
            title = stringResource(R.string.perm_notifications_title),
            granted = state.notificationsGranted,
          )
          HairlineRowDivider()
          CompactPermissionRow(
            iconRes = R.drawable.ic_bluetooth_audio,
            title = stringResource(R.string.perm_bluetooth_title),
            granted = state.bluetoothGranted,
          )

          if (!state.allRuntimeGranted) {
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(
              onClick = {
                hasAttemptedGrant = true
                runCatching { permissionsLauncher.launch(viewModel.requiredPermissions) }
              },
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            ) {
              Text(
                text = stringResource(R.string.onboarding_grant_permissions),
                fontWeight = FontWeight.SemiBold,
              )
            }
            val showSettingsFallback = (hasAttemptedGrant && !state.allRuntimeGranted) ||
              (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && state.coreGranted && !state.notificationsGranted)
            if (showSettingsFallback) {
              Text(
                text = stringResource(R.string.onboarding_denied_settings_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 6.dp),
              )
              TextButton(
                onClick = { runCatching { context.startActivity(viewModel.appSettingsIntent()) } },
                modifier = Modifier.align(Alignment.CenterHorizontally),
              ) {
                Text(stringResource(R.string.onboarding_open_settings))
              }
            }
          }
        }
      }

      // Unified Default Roles Card
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = stringResource(R.string.onboarding_roles_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 4.dp),
          )
          CompactRoleRow(
            iconRes = R.drawable.ic_call,
            title = stringResource(R.string.onboarding_role_dialer),
            active = state.isDefaultDialer,
            onRequest = {
              viewModel.prepareDialerRoleIntent { runCatching { roleOrSettingsLauncher.launch(it) } }
            },
          )
          HairlineRowDivider()
          CompactRoleRow(
            iconRes = R.drawable.ic_chat_bubble_outline,
            title = stringResource(R.string.onboarding_role_sms),
            active = state.isDefaultSms,
            onRequest = {
              viewModel.prepareSmsRoleIntent { runCatching { roleOrSettingsLauncher.launch(it) } }
            },
          )
        }
      }

      // Optional Contact Accounts Card (appears cleanly once Contacts permission is granted)
      AnimatedVisibility(visible = state.contactsGranted) {
        val summary = resolveSelectedAccountsSummary(contactAccountFilter, contactAccountOptions)
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable {
              viewModel.refreshContactAccounts()
              showAccountsDialog = true
            },
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_people),
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Text(
                text = stringResource(R.string.settings_contact_accounts_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = if (contactAccountFilter.isNone) {
                  MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                  MaterialTheme.colorScheme.primary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Text(
              text = stringResource(R.string.onboarding_role_set),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }

      Spacer(Modifier.height(6.dp))
    }
  }

  if (showAccountsDialog) {
    ContactAccountsPickerDialog(
      initialFilter = contactAccountFilter,
      options = contactAccountOptions,
      isLoadingOptions = isLoadingContactAccounts,
      onSave = viewModel::setContactAccountFilter,
      onDismiss = { showAccountsDialog = false },
    )
  }
}

@Composable
internal fun LanguageQuickSwitcher(
  selected: AppLanguage,
  onSelect: (AppLanguage) -> Unit,
) {
  Surface(
    shape = CircleShape,
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
  ) {
    Row(
      modifier = Modifier.padding(3.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      val items = listOf(
        AppLanguage.SYSTEM to stringResource(R.string.lang_short_system),
        AppLanguage.UKRAINIAN to stringResource(R.string.lang_short_uk),
        AppLanguage.ENGLISH to stringResource(R.string.lang_short_en),
      )
      items.forEach { (lang, label) ->
        val active = selected == lang
        Surface(
          shape = CircleShape,
          color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
          modifier = Modifier
            .clip(CircleShape)
            .clickable { onSelect(lang) },
        ) {
          Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) {
              MaterialTheme.colorScheme.onPrimary
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun CompactPermissionRow(
  @DrawableRes iconRes: Int,
  title: String,
  granted: Boolean,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Icon(
      painter = painterResource(iconRes),
      contentDescription = null,
      tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(19.dp),
    )
    Text(
      text = title,
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.weight(1f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (granted) {
      Icon(
        painter = painterResource(R.drawable.ic_check_circle),
        contentDescription = stringResource(R.string.onboarding_permissions_granted),
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(20.dp),
      )
    } else {
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0f),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.size(18.dp),
      ) {
        Box(Modifier.fillMaxSize())
      }
    }
  }
}

@Composable
private fun CompactRoleRow(
  @DrawableRes iconRes: Int,
  title: String,
  active: Boolean,
  onRequest: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .clickable(onClick = onRequest)
      .padding(vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Icon(
      painter = painterResource(iconRes),
      contentDescription = null,
      tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(19.dp),
    )
    Text(
      text = title,
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.weight(1f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (active) {
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
      ) {
        Text(
          text = stringResource(R.string.onboarding_role_active),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
      }
    } else {
      Text(
        text = stringResource(R.string.onboarding_role_set),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

@Composable
private fun HairlineRowDivider() {
  HorizontalDivider(
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    thickness = 0.75.dp,
  )
}
