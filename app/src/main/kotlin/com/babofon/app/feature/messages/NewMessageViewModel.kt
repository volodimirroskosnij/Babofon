package com.babofon.app.feature.messages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.babofon.app.core.model.ContactRowUi
import com.babofon.app.data.contacts.ContactsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import javax.inject.Inject

@HiltViewModel
class NewMessageViewModel @Inject constructor(
  private val contactsRepository: ContactsRepository,
) : ViewModel() {

  private val _query = MutableStateFlow("")
  val query: StateFlow<String> = _query.asStateFlow()

  @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
  val contacts: Flow<PagingData<ContactRowUi>> = _query
    .debounce(120L)
    .flatMapLatest { q -> contactsRepository.observePagedContacts(q) }
    .cachedIn(viewModelScope)

  fun onQueryChange(value: String) {
    _query.value = value
  }
}
