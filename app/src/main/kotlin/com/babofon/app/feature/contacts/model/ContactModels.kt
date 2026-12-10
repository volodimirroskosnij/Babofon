package com.babofon.app.feature.contacts.model

import android.provider.ContactsContract.CommonDataKinds
import androidx.compose.runtime.Immutable
import java.util.concurrent.atomic.AtomicLong

private object ContactEntryIds {
  private val seq = AtomicLong(1L)
  fun next(): Long = seq.getAndIncrement()
}

enum class PhoneLabel(val androidType: Int) {
  MOBILE(CommonDataKinds.Phone.TYPE_MOBILE),
  WORK(CommonDataKinds.Phone.TYPE_WORK),
  HOME(CommonDataKinds.Phone.TYPE_HOME),
  OTHER(CommonDataKinds.Phone.TYPE_OTHER);

  companion object {
    fun fromAndroidType(type: Int): PhoneLabel = when (type) {
      CommonDataKinds.Phone.TYPE_MOBILE -> MOBILE
      CommonDataKinds.Phone.TYPE_WORK -> WORK
      CommonDataKinds.Phone.TYPE_HOME -> HOME
      else -> OTHER
    }
  }
}

enum class EmailLabel(val androidType: Int) {
  PERSONAL(CommonDataKinds.Email.TYPE_HOME),
  WORK(CommonDataKinds.Email.TYPE_WORK),
  OTHER(CommonDataKinds.Email.TYPE_OTHER);

  companion object {
    fun fromAndroidType(type: Int): EmailLabel = when (type) {
      CommonDataKinds.Email.TYPE_HOME -> PERSONAL
      CommonDataKinds.Email.TYPE_WORK -> WORK
      else -> OTHER
    }
  }
}

@Immutable
data class PhoneEntry(
  val number: String,
  val label: PhoneLabel = PhoneLabel.MOBILE,
  val customLabel: String? = null,
  val id: Long = ContactEntryIds.next(),
  val dataId: Long? = null,
  val androidType: Int? = null,
)

@Immutable
data class EmailEntry(
  val address: String,
  val label: EmailLabel = EmailLabel.PERSONAL,
  val customLabel: String? = null,
  val id: Long = ContactEntryIds.next(),
  val dataId: Long? = null,
  val androidType: Int? = null,
)

@Immutable
data class ContactAccount(
  val accountName: String?,
  val accountType: String?,
)

@Immutable
data class ContactDetail(
  val contactId: Long,
  val lookupKey: String,
  val displayName: String,
  val firstName: String,
  val lastName: String,
  val photoUri: String?,
  val isFavorite: Boolean,
  val phones: List<PhoneEntry>,
  val emails: List<EmailEntry>,
  val address: String,
  val birthday: String,
  val note: String,
  val account: ContactAccount,
  val structuredNameDataId: Long? = null,
  val addressDataId: Long? = null,
  val birthdayDataId: Long? = null,
  val noteDataId: Long? = null,
  val replacedPhoneDataIds: List<Long> = emptyList(),
  val replacedEmailDataIds: List<Long> = emptyList(),
)

enum class PhotoAction {
  KEEP,
  REPLACE,
  REMOVE,
}

data class ContactDraft(
  val firstName: String = "",
  val lastName: String = "",
  val phones: List<PhoneEntry> = listOf(PhoneEntry("")),
  val emails: List<EmailEntry> = listOf(EmailEntry("")),
  val address: String = "",
  val birthday: String = "",
  val note: String = "",
  val photoUri: String? = null,
  val photoAction: PhotoAction = PhotoAction.KEEP,
  val account: ContactAccount = ContactAccount(null, null),
  val structuredNameDataId: Long? = null,
  val addressDataId: Long? = null,
  val birthdayDataId: Long? = null,
  val noteDataId: Long? = null,
  val replacedPhoneDataIds: List<Long> = emptyList(),
  val replacedEmailDataIds: List<Long> = emptyList(),
) {
  fun hasValidContent(): Boolean {
    val hasName = firstName.isNotBlank() || lastName.isNotBlank()
    val hasPhone = phones.any { it.number.isNotBlank() }
    val hasEmail = emails.any { it.address.isNotBlank() }
    return hasName || hasPhone || hasEmail
  }
}
