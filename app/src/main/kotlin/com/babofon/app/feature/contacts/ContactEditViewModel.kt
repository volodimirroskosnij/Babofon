package com.babofon.app.feature.contacts

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.data.contacts.ContactAccountFilterMode
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.feature.contacts.model.ContactAccount
import com.babofon.app.feature.contacts.model.ContactDraft
import com.babofon.app.feature.contacts.model.EmailEntry
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneEntry
import com.babofon.app.feature.contacts.model.PhoneLabel
import com.babofon.app.feature.contacts.model.PhotoAction
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@Immutable
data class ContactEditUiState(
  val isEditMode: Boolean = false,
  val isLoading: Boolean = true,
  val isMissingContact: Boolean = false,
  val isSaving: Boolean = false,
  val validationError: Boolean = false,
  val saveError: Boolean = false,
  val availableAccounts: List<ContactAccount> = emptyList(),
  val selectedAccount: ContactAccount = ContactAccount(null, null),
  val firstName: String = "",
  val lastName: String = "",
  val phones: List<PhoneEntry> = listOf(PhoneEntry("")),
  val emails: List<EmailEntry> = listOf(EmailEntry("")),
  val address: String = "",
  val birthday: String = "",
  val note: String = "",
  val photoUri: String? = null,
  val photoAction: PhotoAction = PhotoAction.KEEP,
  val structuredNameDataId: Long? = null,
  val addressDataId: Long? = null,
  val birthdayDataId: Long? = null,
  val noteDataId: Long? = null,
  val replacedPhoneDataIds: List<Long> = emptyList(),
  val replacedEmailDataIds: List<Long> = emptyList(),
)

@HiltViewModel
class ContactEditViewModel @Inject constructor(
  savedStateHandle: SavedStateHandle,
  private val contactsRepository: ContactsRepository,
  private val appPreferences: AppPreferences,
) : ViewModel() {

  private val contactId: Long = savedStateHandle.get<Long>("contactId") ?: -1L
  private val prefillPhone: String = savedStateHandle.get<String>("phone").orEmpty()
  val isEditMode: Boolean = contactId > 0L

  private val _uiState = MutableStateFlow(ContactEditUiState(isEditMode = isEditMode))
  val uiState: StateFlow<ContactEditUiState> = _uiState.asStateFlow()

  private val _saveCompletedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  val saveCompletedEvents: SharedFlow<Unit> = _saveCompletedEvents.asSharedFlow()

  init {
    loadInitial()
  }

  private fun loadInitial() {
    viewModelScope.launch {
      val accounts = contactsRepository.getWritableAccounts()
      val prefs = appPreferences.settingsFlow.first()
      val filter = prefs.contactAccountFilter
      val filterMatchingAccounts = if (filter.mode == ContactAccountFilterMode.SELECTED) {
        accounts.filter { filter.matches(it.accountName, it.accountType) }
      } else {
        accounts
      }
      val preferred = if (prefs.hasAccountPref) {
        filterMatchingAccounts.firstOrNull {
          it.accountName == prefs.preferredAccountName && it.accountType == prefs.preferredAccountType
        }
      } else {
        null
      } ?: filterMatchingAccounts.firstOrNull { it.accountType == "com.google" }
        ?: filterMatchingAccounts.firstOrNull()
        ?: accounts.firstOrNull { it.accountType == "com.google" }
        ?: accounts.firstOrNull()
        ?: ContactAccount(null, null)

      if (isEditMode) {
        val detail = contactsRepository.getContactDetails(contactId, forEdit = true)
        if (detail != null) {
          _uiState.value = ContactEditUiState(
            isEditMode = true,
            isLoading = false,
            availableAccounts = accounts,
            selectedAccount = detail.account,
            firstName = detail.firstName,
            lastName = detail.lastName,
            phones = detail.phones.ifEmpty { listOf(PhoneEntry("")) },
            emails = detail.emails.ifEmpty { listOf(EmailEntry("")) },
            address = detail.address,
            birthday = detail.birthday,
            note = detail.note,
            photoUri = detail.photoUri,
            photoAction = PhotoAction.KEEP,
            structuredNameDataId = detail.structuredNameDataId,
            addressDataId = detail.addressDataId,
            birthdayDataId = detail.birthdayDataId,
            noteDataId = detail.noteDataId,
            replacedPhoneDataIds = detail.replacedPhoneDataIds,
            replacedEmailDataIds = detail.replacedEmailDataIds,
          )
          return@launch
        }
        _uiState.value = ContactEditUiState(
          isEditMode = true,
          isLoading = false,
          isMissingContact = true,
          availableAccounts = accounts,
          selectedAccount = preferred,
        )
        return@launch
      }

      _uiState.value = ContactEditUiState(
        isEditMode = false,
        isLoading = false,
        availableAccounts = accounts,
        selectedAccount = preferred,
        phones = listOf(PhoneEntry(prefillPhone)),
      )
    }
  }

  fun onAccountSelected(account: ContactAccount) {
    _uiState.update { it.copy(selectedAccount = account) }
  }

  fun onFirstNameChange(value: String) {
    _uiState.update { it.copy(firstName = value, validationError = false, saveError = false) }
  }

  fun onLastNameChange(value: String) {
    _uiState.update { it.copy(lastName = value, validationError = false, saveError = false) }
  }

  fun onPhoneChange(index: Int, number: String) {
    _uiState.update { state ->
      val updated = state.phones.toMutableList()
      if (index in updated.indices) updated[index] = updated[index].copy(number = number)
      state.copy(phones = updated, validationError = false, saveError = false)
    }
  }

  fun onPhoneLabelChange(index: Int, label: PhoneLabel) {
    _uiState.update { state ->
      val updated = state.phones.toMutableList()
      if (index in updated.indices) {
        updated[index] = updated[index].copy(label = label, customLabel = null, androidType = null)
      }
      state.copy(phones = updated)
    }
  }

  fun addPhoneRow() {
    _uiState.update { it.copy(phones = it.phones + PhoneEntry("")) }
  }

  fun removePhoneRow(index: Int) {
    _uiState.update { state ->
      val updated = state.phones.toMutableList()
      if (updated.size > 1 && index in updated.indices) {
        updated.removeAt(index)
      } else if (index in updated.indices) {
        updated[index] = PhoneEntry("")
      }
      state.copy(phones = updated)
    }
  }

  fun onEmailChange(index: Int, address: String) {
    _uiState.update { state ->
      val updated = state.emails.toMutableList()
      if (index in updated.indices) updated[index] = updated[index].copy(address = address)
      state.copy(emails = updated, validationError = false, saveError = false)
    }
  }

  fun onEmailLabelChange(index: Int, label: EmailLabel) {
    _uiState.update { state ->
      val updated = state.emails.toMutableList()
      if (index in updated.indices) {
        updated[index] = updated[index].copy(label = label, customLabel = null, androidType = null)
      }
      state.copy(emails = updated)
    }
  }

  fun addEmailRow() {
    _uiState.update { it.copy(emails = it.emails + EmailEntry("")) }
  }

  fun removeEmailRow(index: Int) {
    _uiState.update { state ->
      val updated = state.emails.toMutableList()
      if (updated.size > 1 && index in updated.indices) {
        updated.removeAt(index)
      } else if (index in updated.indices) {
        updated[index] = EmailEntry("")
      }
      state.copy(emails = updated)
    }
  }

  fun onAddressChange(value: String) {
    _uiState.update { it.copy(address = value, validationError = false, saveError = false) }
  }

  fun onBirthdayChange(value: String) {
    _uiState.update { it.copy(birthday = value, validationError = false, saveError = false) }
  }

  fun onNoteChange(value: String) {
    _uiState.update { it.copy(note = value, validationError = false, saveError = false) }
  }

  fun onPhotoPicked(uriString: String?) {
    if (uriString == null) return
    val previous = _uiState.value.photoUri
    if (previous != uriString) {
      contactsRepository.cleanupTempCroppedPhoto(previous)
    }
    _uiState.update { it.copy(photoUri = uriString, photoAction = PhotoAction.REPLACE, saveError = false) }
  }

  fun onPhotoRemoved() {
    contactsRepository.cleanupTempCroppedPhoto(_uiState.value.photoUri)
    _uiState.update { it.copy(photoUri = null, photoAction = PhotoAction.REMOVE, saveError = false) }
  }

  override fun onCleared() {
    contactsRepository.cleanupTempCroppedPhoto(_uiState.value.photoUri)
    super.onCleared()
  }

  fun clearSaveError() {
    _uiState.update { it.copy(saveError = false) }
  }

  fun save() {
    val state = _uiState.value
    if (state.isSaving || state.isLoading) return
    val draft = ContactDraft(
      firstName = state.firstName,
      lastName = state.lastName,
      phones = state.phones,
      emails = state.emails,
      address = state.address,
      birthday = state.birthday,
      note = state.note,
      photoUri = state.photoUri,
      photoAction = state.photoAction,
      account = state.selectedAccount,
      structuredNameDataId = state.structuredNameDataId,
      addressDataId = state.addressDataId,
      birthdayDataId = state.birthdayDataId,
      noteDataId = state.noteDataId,
      replacedPhoneDataIds = state.replacedPhoneDataIds,
      replacedEmailDataIds = state.replacedEmailDataIds,
    )
    if (!draft.hasValidContent()) {
      _uiState.update { it.copy(validationError = true, saveError = false) }
      return
    }
    _uiState.update { it.copy(isSaving = true, saveError = false) }
    viewModelScope.launch {
      val savedOk = withContext(NonCancellable) {
        if (!state.isEditMode) {
          val createdId = contactsRepository.createContact(draft)
          if (createdId != null) {
            appPreferences.setPreferredAccount(state.selectedAccount.accountName, state.selectedAccount.accountType)
            true
          } else {
            false
          }
        } else {
          contactsRepository.updateContact(contactId, draft)
        }
      }
      _uiState.update { it.copy(isSaving = false, saveError = !savedOk) }
      if (savedOk) {
        _saveCompletedEvents.tryEmit(Unit)
      }
    }
  }
}
