package com.babofon.app.feature.contacts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.insertSeparators
import androidx.paging.map
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.model.ContactRowUi
import com.babofon.app.core.model.FavoriteContactUi
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.contacts.ContactAccountFilter
import com.babofon.app.data.contacts.ContactAccountOption
import com.babofon.app.data.contacts.ContactsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

sealed interface ContactsListItem {
  data class Header(val letter: String, val firstContactId: Long) : ContactsListItem
  data class Contact(val row: ContactRowUi) : ContactsListItem
}

@HiltViewModel
class ContactsViewModel @Inject constructor(
  private val contactsRepository: ContactsRepository,
  private val blocklistRepository: BlocklistRepository,
  private val appPreferences: AppPreferences,
) : ViewModel() {

  init {
    blocklistRepository.ensureKeysObserverStarted()
    contactsRepository.ensureObserverStarted()
  }

  val contactAccountFilter: StateFlow<ContactAccountFilter?> = appPreferences.settingsFlow
    .map<_, ContactAccountFilter?> { it.contactAccountFilter }
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = null,
    )

  private val _contactAccountOptions = MutableStateFlow<List<ContactAccountOption>>(emptyList())
  val contactAccountOptions: StateFlow<List<ContactAccountOption>> = _contactAccountOptions.asStateFlow()

  private val _isLoadingContactAccounts = MutableStateFlow(false)
  val isLoadingContactAccounts: StateFlow<Boolean> = _isLoadingContactAccounts.asStateFlow()

  fun refreshContactAccounts() {
    viewModelScope.launch {
      _isLoadingContactAccounts.value = true
      try {
        _contactAccountOptions.value = contactsRepository.getContactAccountOptions()
      } finally {
        _isLoadingContactAccounts.value = false
      }
    }
  }

  fun setContactAccountFilter(filter: ContactAccountFilter) {
    viewModelScope.launch {
      withContext(NonCancellable) {
        appPreferences.setContactAccountFilter(filter)
        contactsRepository.syncFromSystem()
      }
    }
  }

  private val _searchQuery = MutableStateFlow("")

  /** Synchronous search text so rapid typing never drops characters behind Paging flows. */
  var searchQuery by mutableStateOf("")
    private set

  val favorites: StateFlow<List<FavoriteContactUi>> = contactsRepository
    .observeFavorites()
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = emptyList(),
    )

  @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
  val pagedContacts: Flow<PagingData<ContactsListItem>> = _searchQuery
    .debounce(120L)
    .flatMapLatest { query -> contactsRepository.observePagedContacts(query) }
    .map { pagingData ->
      pagingData
        .map { ContactsListItem.Contact(it) }
        .insertSeparators { before: ContactsListItem.Contact?, after: ContactsListItem.Contact? ->
          when {
            after == null -> null
            before == null || before.row.sectionLetter != after.row.sectionLetter ->
              ContactsListItem.Header(after.row.sectionLetter, after.row.id)
            else -> null
          }
        }
    }
    .cachedIn(viewModelScope)

  fun onSearchQueryChange(query: String) {
    searchQuery = query
    _searchQuery.value = query
  }

  fun selectAllContacts(onLoaded: (Set<Long>) -> Unit) {
    val query = _searchQuery.value
    viewModelScope.launch {
      onLoaded(contactsRepository.getAllVisibleContactIds(query).toSet())
    }
  }

  fun setContactsFavorite(contactIds: Set<Long>, favorite: Boolean, onDone: (Boolean, Int) -> Unit) {
    if (contactIds.isEmpty()) return
    viewModelScope.launch {
      val ok = contactsRepository.setContactsFavorite(contactIds, favorite)
      onDone(ok, contactIds.size)
    }
  }

  fun copySelectedNumbers(contactIds: Set<Long>, onLoaded: (List<String>) -> Unit) {
    if (contactIds.isEmpty()) return
    viewModelScope.launch {
      onLoaded(contactsRepository.getPhoneNumbersForContacts(contactIds))
    }
  }

  fun blockContacts(contactIds: Set<Long>, onResult: (Int, BlockActionResult?) -> Unit) {
    if (contactIds.isEmpty()) return
    viewModelScope.launch {
      val numbers = contactsRepository.getPhoneNumbersForContacts(contactIds)
      if (numbers.isEmpty()) {
        onResult(0, null)
        return@launch
      }
      onResult(numbers.size, blocklistRepository.blockNumbers(numbers))
    }
  }

  fun deleteContacts(contactIds: Set<Long>, onDone: (Int) -> Unit) {
    if (contactIds.isEmpty()) return
    viewModelScope.launch {
      onDone(contactsRepository.deleteContacts(contactIds))
    }
  }
}
