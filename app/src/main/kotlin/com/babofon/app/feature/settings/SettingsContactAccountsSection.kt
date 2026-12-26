package com.babofon.app.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.babofon.app.R
import com.babofon.app.data.contacts.ContactAccountFilter
import com.babofon.app.data.contacts.ContactAccountFilterCodec
import com.babofon.app.data.contacts.ContactAccountFilterMode
import com.babofon.app.data.contacts.ContactAccountOption
import java.util.Locale

private val ContactAccountFilterSaver: Saver<ContactAccountFilter, ArrayList<String>> = Saver(
  save = { filter ->
    ArrayList<String>(filter.selectedKeys.size + 1).apply {
      add(filter.mode.name)
      addAll(filter.selectedKeys)
    }
  },
  restore = { saved ->
    val mode = saved.firstOrNull()?.let {
      runCatching { ContactAccountFilterMode.valueOf(it) }.getOrNull()
    } ?: ContactAccountFilterMode.NONE
    when (mode) {
      ContactAccountFilterMode.ALL -> ContactAccountFilter.All
      ContactAccountFilterMode.NONE -> ContactAccountFilter.None
      ContactAccountFilterMode.SELECTED -> ContactAccountFilter.selected(saved.drop(1).toSet())
    }
  },
)

@Composable
internal fun ContactAccountsSettingsCard(
  filter: ContactAccountFilter,
  options: List<ContactAccountOption>,
  onOpenPicker: () -> Unit,
) {
  val summaryText = resolveSelectedAccountsSummary(filter, options)

  SettingsCard {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .clickable(onClick = onOpenPicker)
        .padding(vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Text(
          text = stringResource(R.string.settings_contact_accounts_title),
          style = MaterialTheme.typography.titleSmall,
        )
        Text(
          text = summaryText,
          style = MaterialTheme.typography.bodySmall,
          color = if (filter.isNone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.Medium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = stringResource(R.string.settings_contact_accounts_desc),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        painter = painterResource(R.drawable.ic_people),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}

@Composable
fun ContactAccountsPickerDialog(
  initialFilter: ContactAccountFilter,
  options: List<ContactAccountOption>,
  isLoadingOptions: Boolean = false,
  onSave: (ContactAccountFilter) -> Unit,
  onDismiss: () -> Unit,
) {
  var draft by rememberSaveable(initialFilter, stateSaver = ContactAccountFilterSaver) {
    mutableStateOf(initialFilter)
  }

  // Include any saved key whose account is no longer present on the device so the user can uncheck it.
  val mergedOptions = remember(options, initialFilter) {
    val existingKeys = options.mapTo(HashSet()) { it.key }
    val orphans = initialFilter.selectedKeys
      .filterNot { it in existingKeys }
      .mapNotNull { key ->
        ContactAccountFilterCodec.parseKey(key)?.let { parsed ->
          ContactAccountOption(
            accountName = parsed.accountName,
            accountType = parsed.accountType,
            contactCount = 0,
            isWritable = false,
          )
        }
      }
    options + orphans
  }
  val allKnownKeys = remember(mergedOptions) { mergedOptions.mapTo(HashSet()) { it.key } }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.settings_contact_accounts_dialog_title)) },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 380.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        val allSelected = draft.isAll
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable {
              draft = if (allSelected) ContactAccountFilter.None else ContactAccountFilter.All
            }
            .padding(horizontal = 4.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Checkbox(
            checked = allSelected,
            onCheckedChange = { checked ->
              draft = if (checked) ContactAccountFilter.All else ContactAccountFilter.None
            },
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.settings_contact_accounts_all),
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = stringResource(R.string.settings_contact_accounts_all_desc),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        if (isLoadingOptions && mergedOptions.isEmpty()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 20.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
          }
        } else if (mergedOptions.isEmpty()) {
          Text(
            text = stringResource(R.string.settings_contact_accounts_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
          )
        } else {
          mergedOptions.forEach { option ->
            val key = option.key
            val checked = draft.isAll || key in draft.selectedKeys
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable {
                  draft = ContactAccountFilterCodec.toggleAccount(draft, key, allKnownKeys)
                }
                .padding(horizontal = 4.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Checkbox(
                checked = checked,
                onCheckedChange = {
                  draft = ContactAccountFilterCodec.toggleAccount(draft, key, allKnownKeys)
                },
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = accountDisplayTitle(option.accountName, option.accountType),
                  style = MaterialTheme.typography.bodyMedium,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = accountDisplaySubtitle(option.accountType, option.contactCount),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
              ) {
                Text(
                  text = option.contactCount.toString(),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          onSave(draft)
          onDismiss()
        },
      ) {
        Text(stringResource(R.string.contact_save))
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
fun resolveSelectedAccountsSummary(
  filter: ContactAccountFilter,
  options: List<ContactAccountOption>,
): String {
  if (filter.isNone) {
    return stringResource(R.string.settings_contact_accounts_none)
  }
  if (filter.isAll) {
    return stringResource(R.string.settings_contact_accounts_all)
  }
  val optionByKey = options.associateBy { it.key }
  val labels = filter.selectedKeys.map { key ->
    val opt = optionByKey[key]
    if (opt != null) {
      accountDisplayTitle(opt.accountName, opt.accountType)
    } else {
      val parsed = ContactAccountFilterCodec.parseKey(key)
      accountDisplayTitle(parsed?.accountName, parsed?.accountType)
    }
  }.sorted()
  return if (labels.size <= 2) {
    labels.joinToString(", ")
  } else {
    stringResource(R.string.settings_contact_accounts_selected_count, labels.size)
  }
}

@Composable
private fun accountDisplayTitle(accountName: String?, accountType: String?): String {
  val cleanName = accountName?.trim().orEmpty()
  if (cleanName.isNotEmpty()) return cleanName
  val lowerType = accountType?.trim()?.lowercase(Locale.US).orEmpty()
  return when {
    "sim" in lowerType || "usim" in lowerType || "uim" in lowerType || "adn" in lowerType ->
      stringResource(R.string.settings_contact_accounts_type_sim)
    else -> stringResource(R.string.contact_account_device)
  }
}

@Composable
private fun accountDisplaySubtitle(accountType: String?, contactCount: Int): String {
  val lowerType = accountType?.trim()?.lowercase(Locale.US).orEmpty()
  val typeLabel = when {
    lowerType == "com.google" -> stringResource(R.string.settings_contact_accounts_type_google)
    lowerType.isEmpty() ||
      "local" in lowerType ||
      "phone" in lowerType ||
      "device" in lowerType ||
      "oplus" in lowerType ||
      "oneplus" in lowerType ||
      "vnd.sec.contact.phone" in lowerType -> stringResource(R.string.settings_contact_accounts_type_device)
    "sim" in lowerType || "usim" in lowerType || "uim" in lowerType || "adn" in lowerType ->
      stringResource(R.string.settings_contact_accounts_type_sim)
    else -> accountType?.trim().orEmpty()
  }
  val countText = pluralStringResource(R.plurals.contact_account_count, contactCount, contactCount)
  return "$typeLabel • $countText"
}
