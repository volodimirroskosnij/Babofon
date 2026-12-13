package com.babofon.app.feature.messages

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.filter
import com.babofon.app.core.model.ContactRowUi
import com.babofon.app.data.contacts.ContactsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject

@HiltViewModel
class NewMessageViewModel @Inject constructor(
  private val contactsRepository: ContactsRepository,
) : ViewModel() {

  private val _query = MutableStateFlow("")
  var query by mutableStateOf("")
    private set

  @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
  val contacts: Flow<PagingData<ContactRowUi>> = _query
    .debounce(120L)
    .flatMapLatest { q ->
      contactsRepository.observePagedContacts(q)
        .map { pagingData -> pagingData.filter { it.phoneNumber.isNotBlank() } }
    }
    .cachedIn(viewModelScope)

  fun onQueryChange(value: String) {
    query = value
    _query.value = value
  }
}
