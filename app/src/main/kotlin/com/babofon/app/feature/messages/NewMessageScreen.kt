package com.babofon.app.feature.messages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.babofon.app.R
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.pagedRefreshStateItems

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewMessageScreen(
  onBackClick: () -> Unit,
  onSelectAddress: (String) -> Unit,
  viewModel: NewMessageViewModel = hiltViewModel(),
) {
  val query by viewModel.query.collectAsStateWithLifecycle()
  val lazyContacts = viewModel.contacts.collectAsLazyPagingItems()

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.sms_new_title)) },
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
        .consumeWindowInsets(innerPadding)
        .imePadding(),
    ) {
      OutlinedTextField(
        value = query,
        onValueChange = viewModel::onQueryChange,
        label = { Text(stringResource(R.string.sms_recipient_hint)) },
        singleLine = true,
        trailingIcon = {
          if (query.isNotEmpty()) {
            IconButton(onClick = { viewModel.onQueryChange("") }) {
              Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.action_clear),
              )
            }
          }
        },
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp),
      )

      val cleanRecipient = query.trim()
      if (cleanRecipient.isNotEmpty() && cleanRecipient.any { it.isDigit() } && cleanRecipient.none { it.isLetter() }) {
        Surface(
          onClick = { onSelectAddress(cleanRecipient) },
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_send),
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(10.dp))
            Text(
              text = stringResource(R.string.sms_start_chat_with, cleanRecipient),
              style = MaterialTheme.typography.bodyLarge,
              fontWeight = FontWeight.Medium,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      LazyColumn(modifier = Modifier.fillMaxSize()) {
        pagedRefreshStateItems(
          loadState = lazyContacts.loadState.refresh,
          itemCount = lazyContacts.itemCount,
          emptyTextRes = R.string.contacts_empty,
          keyPrefix = "recipients",
        )

        items(
          count = lazyContacts.itemCount,
          key = lazyContacts.itemKey { it.id },
        ) { index ->
          val contact = lazyContacts[index] ?: return@items
          if (contact.phoneNumber.isBlank()) return@items
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onSelectAddress(contact.phoneNumber) }
              .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            ContactAvatar(displayName = contact.displayName, photoUri = contact.photoUri, size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = contact.displayName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = contact.phoneNumber,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
  }
}
