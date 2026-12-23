package com.babofon.app.data.contacts

import android.accounts.AccountManager
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import com.babofon.app.R
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.data.local.ContactCacheEntity
import com.babofon.app.feature.contacts.model.ContactAccount
import com.babofon.app.feature.contacts.model.ContactDraft
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneLabel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class RawContactInfo(
  val rawContactId: Long,
  val accountName: String?,
  val accountType: String?,
)

@Singleton
class ContactsContentHelper @Inject constructor(
  @ApplicationContext private val context: Context,
  private val normalizer: PhoneNumberNormalizer,
) {
  private val resolver: ContentResolver = context.contentResolver

  fun getWritableAccounts(hasReadContacts: Boolean): List<ContactAccount> {
    val result = LinkedHashSet<ContactAccount>()
    result.add(ContactAccount(accountName = null, accountType = null))
    if (!hasReadContacts) return result.toList()

    val writableTypes = runCatching {
      ContentResolver.getSyncAdapterTypes()
        .filter { it.authority == ContactsContract.AUTHORITY && it.supportsUploading() }
        .map { it.accountType }
        .toSet()
    }.getOrDefault(emptySet())

    runCatching {
      val accountManager = AccountManager.get(context)
      accountManager.accounts.forEach { acc ->
        if (acc.type in writableTypes || acc.type == "com.google") {
          result.add(ContactAccount(accountName = acc.name, accountType = acc.type))
        }
      }
    }

    runCatching {
      resolver.query(
        ContactsContract.RawContacts.CONTENT_URI,
        arrayOf(
          ContactsContract.RawContacts.ACCOUNT_NAME,
          ContactsContract.RawContacts.ACCOUNT_TYPE,
        ),
        "${ContactsContract.RawContacts.DELETED} = 0",
        null,
        null,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val name = cursor.getString(0)
          val type = cursor.getString(1)
          if (!name.isNullOrBlank() && !type.isNullOrBlank() && (type in writableTypes || type == "com.google")) {
            result.add(ContactAccount(accountName = name, accountType = type))
          }
        }
      }
    }

    return result.toList()
  }

  fun appendDraftInsertOperations(
    ops: ArrayList<ContentProviderOperation>,
    rawContactBackRefIndex: Int?,
    rawContactId: Long?,
    draft: ContactDraft,
    includeStructuredName: Boolean,
    replacementPhotoBytes: ByteArray?,
  ) {
    fun newDataInsert(): ContentProviderOperation.Builder {
      val builder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
      if (rawContactBackRefIndex != null) {
        builder.withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactBackRefIndex)
      } else if (rawContactId != null) {
        builder.withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
      }
      return builder
    }

    if (includeStructuredName && (draft.firstName.isNotBlank() || draft.lastName.isNotBlank())) {
      ops.add(
        newDataInsert()
          .withValue(ContactsContract.Data.MIMETYPE, CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
          .withValue(CommonDataKinds.StructuredName.GIVEN_NAME, draft.firstName.trim())
          .withValue(CommonDataKinds.StructuredName.FAMILY_NAME, draft.lastName.trim())
          .build(),
      )
    }

    draft.phones.filter { it.number.isNotBlank() }.forEach { phone ->
      val op = newDataInsert()
        .withValue(ContactsContract.Data.MIMETYPE, CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
        .withValue(CommonDataKinds.Phone.NUMBER, phone.number.trim())
      if (phone.label == PhoneLabel.OTHER && !phone.customLabel.isNullOrBlank()) {
        op.withValue(CommonDataKinds.Phone.TYPE, CommonDataKinds.Phone.TYPE_CUSTOM)
        op.withValue(CommonDataKinds.Phone.LABEL, phone.customLabel)
      } else {
        op.withValue(CommonDataKinds.Phone.TYPE, phone.androidType ?: phone.label.androidType)
      }
      ops.add(op.build())
    }

    draft.emails.filter { it.address.isNotBlank() }.forEach { email ->
      val op = newDataInsert()
        .withValue(ContactsContract.Data.MIMETYPE, CommonDataKinds.Email.CONTENT_ITEM_TYPE)
        .withValue(CommonDataKinds.Email.ADDRESS, email.address.trim())
      if (email.label == EmailLabel.OTHER && !email.customLabel.isNullOrBlank()) {
        op.withValue(CommonDataKinds.Email.TYPE, CommonDataKinds.Email.TYPE_CUSTOM)
        op.withValue(CommonDataKinds.Email.LABEL, email.customLabel)
      } else {
        op.withValue(CommonDataKinds.Email.TYPE, email.androidType ?: email.label.androidType)
      }
      ops.add(op.build())
    }

    if (draft.address.isNotBlank()) {
      ops.add(
        newDataInsert()
          .withValue(ContactsContract.Data.MIMETYPE, CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE)
          .withValue(CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS, draft.address.trim())
          .withValue(CommonDataKinds.StructuredPostal.TYPE, CommonDataKinds.StructuredPostal.TYPE_HOME)
          .build(),
      )
    }

    if (draft.birthday.isNotBlank()) {
      ops.add(
        newDataInsert()
          .withValue(ContactsContract.Data.MIMETYPE, CommonDataKinds.Event.CONTENT_ITEM_TYPE)
          .withValue(CommonDataKinds.Event.START_DATE, draft.birthday.trim())
          .withValue(CommonDataKinds.Event.TYPE, CommonDataKinds.Event.TYPE_BIRTHDAY)
          .build(),
      )
    }

    if (draft.note.isNotBlank()) {
      ops.add(
        newDataInsert()
          .withValue(ContactsContract.Data.MIMETYPE, CommonDataKinds.Note.CONTENT_ITEM_TYPE)
          .withValue(CommonDataKinds.Note.NOTE, draft.note.trim())
          .build(),
      )
    }

    if (replacementPhotoBytes != null) {
      ops.add(
        newDataInsert()
          .withValue(ContactsContract.Data.MIMETYPE, CommonDataKinds.Photo.CONTENT_ITEM_TYPE)
          .withValue(CommonDataKinds.Photo.PHOTO, replacementPhotoBytes)
          .build(),
      )
    }
  }

  fun findFirstDataId(rawContactId: Long, mimetype: String): Long? = runCatching {
    resolver.query(
      ContactsContract.Data.CONTENT_URI,
      arrayOf(ContactsContract.Data._ID),
      "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
      arrayOf(rawContactId.toString(), mimetype),
      "${ContactsContract.Data._ID} ASC",
    )?.use { cursor ->
      if (cursor.moveToFirst()) cursor.getLong(0) else null
    }
  }.getOrNull()

  fun findAnyRawContactId(contactId: Long): Long? = runCatching {
    resolver.query(
      ContactsContract.RawContacts.CONTENT_URI,
      arrayOf(ContactsContract.RawContacts._ID),
      "${ContactsContract.RawContacts.CONTACT_ID} = ? AND ${ContactsContract.RawContacts.DELETED} = 0",
      arrayOf(contactId.toString()),
      null,
    )?.use { cursor ->
      if (cursor.moveToFirst()) cursor.getLong(0) else null
    }
  }.getOrNull()

  fun pickPrimaryWritableRaw(raws: List<RawContactInfo>): RawContactInfo? {
    val adapters = ContentResolver.getSyncAdapterTypes()
      .filter { it.authority == ContactsContract.AUTHORITY }
    val writableTypes = adapters.filter { it.supportsUploading() }.map { it.accountType }.toSet()
    val readOnlySyncTypes = adapters.filterNot { it.supportsUploading() }.map { it.accountType }.toSet()
    val knownReadOnly = setOf(
      "com.whatsapp",
      "org.telegram.messenger",
      "com.viber.voip",
      "com.facebook.orca",
      "org.thoughtcrime.securesms",
      "com.skype.raider",
    )
    return raws.firstOrNull { it.accountType == "com.google" }
      ?: raws.firstOrNull { it.accountType == null || it.accountType in writableTypes }
      ?: raws.firstOrNull { it.accountType !in readOnlySyncTypes && it.accountType !in knownReadOnly }
  }

  fun queryPrimaryAccountsByContact(): Map<Long, ContactAccount> {
    val byContact = HashMap<Long, MutableList<RawContactInfo>>()
    runCatching {
      resolver.query(
        ContactsContract.RawContacts.CONTENT_URI,
        arrayOf(
          ContactsContract.RawContacts._ID,
          ContactsContract.RawContacts.CONTACT_ID,
          ContactsContract.RawContacts.ACCOUNT_NAME,
          ContactsContract.RawContacts.ACCOUNT_TYPE,
        ),
        "${ContactsContract.RawContacts.DELETED} = 0",
        null,
        null,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val rawId = cursor.getLong(0)
          val contactId = cursor.getLong(1)
          byContact.getOrPut(contactId) { mutableListOf() }.add(
            RawContactInfo(
              rawContactId = rawId,
              accountName = cursor.getString(2),
              accountType = cursor.getString(3),
            ),
          )
        }
      }
    }
    val result = HashMap<Long, ContactAccount>(byContact.size)
    byContact.forEach { (contactId, raws) ->
      pickPrimaryWritableRaw(raws)?.let {
        result[contactId] = ContactAccount(it.accountName, it.accountType)
      }
    }
    return result
  }

  fun findPrimaryWritableRawContact(contactId: Long): RawContactInfo? {
    val raws = mutableListOf<RawContactInfo>()
    runCatching {
      resolver.query(
        ContactsContract.RawContacts.CONTENT_URI,
        arrayOf(
          ContactsContract.RawContacts._ID,
          ContactsContract.RawContacts.ACCOUNT_NAME,
          ContactsContract.RawContacts.ACCOUNT_TYPE,
        ),
        "${ContactsContract.RawContacts.CONTACT_ID} = ? AND ${ContactsContract.RawContacts.DELETED} = 0",
        arrayOf(contactId.toString()),
        null,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          raws.add(
            RawContactInfo(
              rawContactId = cursor.getLong(0),
              accountName = cursor.getString(1),
              accountType = cursor.getString(2),
            ),
          )
        }
      }
    }
    return pickPrimaryWritableRaw(raws)
  }

  fun lookupContactIdForRaw(rawContactId: Long): Long? = runCatching {
    resolver.query(
      ContactsContract.RawContacts.CONTENT_URI,
      arrayOf(ContactsContract.RawContacts.CONTACT_ID),
      "${ContactsContract.RawContacts._ID} = ?",
      arrayOf(rawContactId.toString()),
      null,
    )?.use { cursor ->
      if (cursor.moveToFirst()) return@runCatching cursor.getLong(0)
    }
    null
  }.getOrNull()

  fun observeSystemChanges(hasReadContacts: () -> Boolean): Flow<Unit> = callbackFlow {
    if (!hasReadContacts()) {
      awaitClose {}
      return@callbackFlow
    }
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
      override fun onChange(selfChange: Boolean) {
        trySend(Unit)
      }
    }
    val registered = runCatching {
      resolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
    }.isSuccess
    awaitClose {
      if (registered) {
        runCatching { resolver.unregisterContentObserver(observer) }
      }
    }
  }

  fun queryPhonesByContact(): Map<Long, List<String>> {
    val result = HashMap<Long, MutableList<String>>()
    resolver.query(
      CommonDataKinds.Phone.CONTENT_URI,
      arrayOf(
        CommonDataKinds.Phone.CONTACT_ID,
        CommonDataKinds.Phone.NUMBER,
        CommonDataKinds.Phone.IS_SUPER_PRIMARY,
      ),
      null,
      null,
      "${CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC, ${CommonDataKinds.Phone._ID} ASC",
    )?.use { cursor ->
      while (cursor.moveToNext()) {
        val contactId = cursor.getLong(0)
        val rawNumber = cursor.getString(1)?.trim().orEmpty()
        if (rawNumber.isNotEmpty()) {
          result.getOrPut(contactId) { mutableListOf() }.add(rawNumber)
        }
      }
    }
    return result
  }

  fun queryEmailsByContact(): Map<Long, String> {
    val result = HashMap<Long, String>()
    resolver.query(
      CommonDataKinds.Email.CONTENT_URI,
      arrayOf(
        CommonDataKinds.Email.CONTACT_ID,
        CommonDataKinds.Email.ADDRESS,
        CommonDataKinds.Email.IS_PRIMARY,
      ),
      null,
      null,
      "${CommonDataKinds.Email.IS_PRIMARY} DESC, ${CommonDataKinds.Email._ID} ASC",
    )?.use { cursor ->
      while (cursor.moveToNext()) {
        val contactId = cursor.getLong(0)
        val address = cursor.getString(1)?.trim().orEmpty()
        if (address.isNotEmpty() && !result.containsKey(contactId)) {
          result[contactId] = address
        }
      }
    }
    return result
  }

  fun queryContacts(
    phonesByContact: Map<Long, List<String>>,
    emailsByContact: Map<Long, String>,
    region: String,
    existingById: Map<Long, ContactCacheEntity>,
    existingPhoneCounts: Map<Long, Int>,
    allowSkip: Boolean,
    reusedIdsOut: MutableSet<Long>,
  ): List<ContactCacheEntity> {
    val entities = mutableListOf<ContactCacheEntity>()
    resolver.query(
      ContactsContract.Contacts.CONTENT_URI,
      arrayOf(
        ContactsContract.Contacts._ID,
        ContactsContract.Contacts.LOOKUP_KEY,
        ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
        ContactsContract.Contacts.STARRED,
        ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
        ContactsContract.Contacts.CONTACT_LAST_UPDATED_TIMESTAMP,
      ),
      null,
      null,
      null,
    )?.use { cursor ->
      while (cursor.moveToNext()) {
        val contactId = cursor.getLong(0)
        val lookupKey = cursor.getString(1).orEmpty()
        val rawName = cursor.getString(2)?.trim().orEmpty()
        val starred = cursor.getInt(3) == 1
        val photoUri = cursor.getString(4)
        val updatedAt = cursor.getLong(5)

        val phones = phonesByContact[contactId].orEmpty()
        val primaryEmail = emailsByContact[contactId]
        val emailLower = primaryEmail?.lowercase(Locale.getDefault())
        val prev = existingById[contactId]
        val canReuse = allowSkip &&
          prev != null &&
          prev.updatedAtMillis > 0L &&
          prev.updatedAtMillis == updatedAt &&
          prev.isFavorite == starred &&
          prev.photoUri == photoUri &&
          prev.primaryEmail == emailLower &&
          (rawName.isNotEmpty() && prev.displayName == rawName) &&
          (existingPhoneCounts[contactId] ?: 0) == phones.size

        if (canReuse) {
          reusedIdsOut.add(contactId)
          entities.add(prev!!)
          continue
        }

        val primaryPhoneRaw = phones.firstOrNull().orEmpty()
        val primaryPhoneFormatted = if (primaryPhoneRaw.isNotEmpty()) {
          normalizer.analyze(primaryPhoneRaw, region).formatted
        } else {
          ""
        }

        val displayName = rawName.ifEmpty {
          primaryPhoneFormatted.ifEmpty { primaryEmail ?: context.getString(R.string.call_unknown_number) }
        }

        val normalizedPhones = phones
          .flatMap { raw ->
            val analyzed = normalizer.analyze(raw, region)
            listOf(raw.filter { ch -> ch.isDigit() }, analyzed.e164)
          }
          .filter { it.isNotEmpty() }
          .distinct()
          .joinToString(" ")

        entities.add(
          ContactCacheEntity(
            contactId = contactId,
            lookupKey = lookupKey,
            displayName = displayName,
            searchName = displayName.lowercase(Locale.getDefault()),
            primaryPhone = primaryPhoneFormatted,
            primaryEmail = emailLower,
            normalizedPhones = normalizedPhones,
            t9Digits = normalizer.toT9Digits(displayName),
            photoUri = photoUri,
            isFavorite = starred,
            sectionLetter = ContactsSyncMapper.computeSectionLetter(displayName),
            sortKey = ContactsSyncMapper.computeSortKey(displayName, primaryPhoneFormatted, primaryEmail),
            updatedAtMillis = updatedAt,
          ),
        )
      }
    }
    return entities
  }
}
