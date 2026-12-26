package com.babofon.app.data.contacts

import android.accounts.AccountManager
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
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

data class RawAccountFilterResult(
  val allowedContactIds: Set<Long>,
  val allowedRawContactIds: Set<Long>,
  val mixedContactIds: Set<Long>,
)

data class MixedContactOverride(
  val displayName: String?,
  val displayPhotoUri: String?,
  val hasAnyPhoto: Boolean,
)

data class ContactAccountMatchInfo(
  val isAllowed: Boolean,
  val isMixed: Boolean,
  val allowedRawIds: Set<Long>,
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

  /** Lists all contact accounts discovered in RawContacts plus writable Google/Device accounts. */
  fun getContactAccountOptions(hasReadContacts: Boolean): List<ContactAccountOption> {
    if (!hasReadContacts) return emptyList()

    val writableTypes = runCatching {
      ContentResolver.getSyncAdapterTypes()
        .filter { it.authority == ContactsContract.AUTHORITY && it.supportsUploading() }
        .map { it.accountType }
        .toSet()
    }.getOrDefault(emptySet())

    val contactIdsByKey = LinkedHashMap<String, MutableSet<Long>>()
    val accountMetaByKey = LinkedHashMap<String, ContactAccount>()

    runCatching {
      resolver.query(
        ContactsContract.RawContacts.CONTENT_URI,
        arrayOf(
          ContactsContract.RawContacts.CONTACT_ID,
          ContactsContract.RawContacts.ACCOUNT_NAME,
          ContactsContract.RawContacts.ACCOUNT_TYPE,
        ),
        "${ContactsContract.RawContacts.DELETED} = 0",
        null,
        null,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val contactId = cursor.getLong(0)
          if (contactId <= 0L) continue
          val name = cursor.getString(1)?.trim()?.takeIf { it.isNotEmpty() }
          val type = cursor.getString(2)?.trim()?.takeIf { it.isNotEmpty() }
          val key = ContactAccountFilterCodec.keyOf(name, type)
          accountMetaByKey.putIfAbsent(key, ContactAccount(accountName = name, accountType = type))
          contactIdsByKey.getOrPut(key) { HashSet() }.add(contactId)
        }
      }
    }

    runCatching {
      val accountManager = AccountManager.get(context)
      accountManager.accounts.forEach { acc ->
        if (acc.type == "com.google" || acc.type in writableTypes) {
          val key = ContactAccountFilterCodec.keyOf(acc.name, acc.type)
          accountMetaByKey.putIfAbsent(key, ContactAccount(accountName = acc.name, accountType = acc.type))
          contactIdsByKey.putIfAbsent(key, HashSet())
        }
      }
    }

    return accountMetaByKey.entries
      .map { (key, acc) ->
        val count = contactIdsByKey[key]?.size ?: 0
        val writable = acc.accountType == null || acc.accountType == "com.google" || acc.accountType in writableTypes
        ContactAccountOption(
          accountName = acc.accountName,
          accountType = acc.accountType,
          contactCount = count,
          isWritable = writable,
        )
      }
      .sortedWith(
        compareBy<ContactAccountOption> { ContactAccountFilterCodec.accountCategoryPriority(it.accountType) }
          .thenBy { it.accountName.orEmpty().lowercase(Locale.getDefault()) }
          .thenBy { it.accountType.orEmpty().lowercase(Locale.getDefault()) },
      )
  }

  fun resolveAllowedRawContacts(filter: ContactAccountFilter): RawAccountFilterResult? {
    if (filter.isAll) return null
    if (filter.isNone) {
      return RawAccountFilterResult(
        allowedContactIds = emptySet(),
        allowedRawContactIds = emptySet(),
        mixedContactIds = emptySet(),
      )
    }
    val allowedContacts = HashSet<Long>()
    val disallowedContacts = HashSet<Long>()
    val allowedRaws = HashSet<Long>()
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
          if (contactId <= 0L) continue
          val name = cursor.getString(2)
          val type = cursor.getString(3)
          if (filter.matches(name, type)) {
            allowedContacts.add(contactId)
            allowedRaws.add(rawId)
          } else {
            disallowedContacts.add(contactId)
          }
        }
      }
    }
    val mixed = HashSet<Long>()
    for (cid in allowedContacts) {
      if (cid in disallowedContacts) mixed.add(cid)
    }
    return RawAccountFilterResult(
      allowedContactIds = allowedContacts,
      allowedRawContactIds = allowedRaws,
      mixedContactIds = mixed,
    )
  }

  fun inspectContactAccountMatch(contactId: Long, filter: ContactAccountFilter): ContactAccountMatchInfo {
    if (filter.isAll) {
      return ContactAccountMatchInfo(isAllowed = true, isMixed = false, allowedRawIds = emptySet())
    }
    if (filter.isNone) {
      return ContactAccountMatchInfo(isAllowed = false, isMixed = false, allowedRawIds = emptySet())
    }
    val allowedRaws = HashSet<Long>()
    var hasDisallowed = false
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
          val rawId = cursor.getLong(0)
          val name = cursor.getString(1)
          val type = cursor.getString(2)
          if (filter.matches(name, type)) {
            allowedRaws.add(rawId)
          } else {
            hasDisallowed = true
          }
        }
      }
    }
    return ContactAccountMatchInfo(
      isAllowed = allowedRaws.isNotEmpty(),
      isMixed = allowedRaws.isNotEmpty() && hasDisallowed,
      allowedRawIds = allowedRaws,
    )
  }

  fun queryMixedAccountOverrides(
    mixedContactIds: Set<Long>,
    allowedRawContactIds: Set<Long>,
  ): Map<Long, MixedContactOverride> {
    if (mixedContactIds.isEmpty() || allowedRawContactIds.isEmpty()) return emptyMap()
    val nameByContact = HashMap<Long, String>()
    val displayPhotoByContact = HashMap<Long, String>()
    val hasPhotoContacts = HashSet<Long>()

    mixedContactIds.toList().chunked(200).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = arrayOf(
        *chunk.map { it.toString() }.toTypedArray(),
        CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
        CommonDataKinds.Photo.CONTENT_ITEM_TYPE,
      )
      runCatching {
        resolver.query(
          ContactsContract.Data.CONTENT_URI,
          arrayOf(
            ContactsContract.Data.CONTACT_ID,
            ContactsContract.Data.RAW_CONTACT_ID,
            ContactsContract.Data.MIMETYPE,
            CommonDataKinds.StructuredName.DISPLAY_NAME,
            CommonDataKinds.Photo.PHOTO_FILE_ID,
            CommonDataKinds.Photo.PHOTO,
          ),
          "${ContactsContract.Data.CONTACT_ID} IN ($placeholders) AND ${ContactsContract.Data.MIMETYPE} IN (?, ?)",
          args,
          "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, ${ContactsContract.Data._ID} ASC",
        )?.use { cursor ->
          while (cursor.moveToNext()) {
            val contactId = cursor.getLong(0)
            val rawId = cursor.getLong(1)
            if (rawId !in allowedRawContactIds) continue
            val mime = cursor.getString(2) ?: continue
            when (mime) {
              CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE -> {
                if (!nameByContact.containsKey(contactId)) {
                  val dn = cursor.getString(3)?.trim().orEmpty()
                  if (dn.isNotEmpty()) {
                    nameByContact[contactId] = dn
                  }
                }
              }
              CommonDataKinds.Photo.CONTENT_ITEM_TYPE -> {
                val photoFileId = if (!cursor.isNull(4)) cursor.getLong(4) else 0L
                val hasBlob = !cursor.isNull(5)
                if (photoFileId > 0L) {
                  hasPhotoContacts.add(contactId)
                  if (!displayPhotoByContact.containsKey(contactId)) {
                    val uri = ContentUris.withAppendedId(ContactsContract.DisplayPhoto.CONTENT_URI, photoFileId)
                    if (canOpenPhotoUri(uri)) {
                      displayPhotoByContact[contactId] = uri.toString()
                    }
                  }
                } else if (hasBlob) {
                  hasPhotoContacts.add(contactId)
                }
              }
            }
          }
        }
      }
    }

    val result = HashMap<Long, MixedContactOverride>(mixedContactIds.size)
    for (cid in mixedContactIds) {
      result[cid] = MixedContactOverride(
        displayName = nameByContact[cid],
        displayPhotoUri = displayPhotoByContact[cid],
        hasAnyPhoto = cid in hasPhotoContacts,
      )
    }
    return result
  }

  private fun canOpenPhotoUri(uri: Uri): Boolean = runCatching {
    resolver.openInputStream(uri)?.use { it.read() != -1 } ?: false
  }.getOrDefault(false)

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

  fun findPrimaryWritableRawContact(
    contactId: Long,
    filter: ContactAccountFilter = ContactAccountFilter.All,
  ): RawContactInfo? {
    if (filter.isNone) return null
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
    if (filter.mode == ContactAccountFilterMode.SELECTED) {
      val filtered = raws.filter { filter.matches(it.accountName, it.accountType) }
      return pickPrimaryWritableRaw(filtered)
    }
    return pickPrimaryWritableRaw(raws)
  }

  fun queryPhoneNumbersForRawContacts(contactId: Long, allowedRawIds: Set<Long>): List<String> {
    if (allowedRawIds.isEmpty()) return emptyList()
    val numbers = mutableListOf<String>()
    runCatching {
      resolver.query(
        CommonDataKinds.Phone.CONTENT_URI,
        arrayOf(CommonDataKinds.Phone.NUMBER, CommonDataKinds.Phone.RAW_CONTACT_ID),
        "${CommonDataKinds.Phone.CONTACT_ID} = ?",
        arrayOf(contactId.toString()),
        null,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val rawId = cursor.getLong(1)
          if (rawId !in allowedRawIds) continue
          val num = cursor.getString(0)?.trim().orEmpty()
          if (num.isNotEmpty()) numbers.add(num)
        }
      }
    }
    return numbers
  }

  fun queryPhoneNumbersForContacts(
    contactIds: Set<Long>,
    allowedRawContactIds: Set<Long>? = null,
  ): List<String> {
    if (contactIds.isEmpty()) return emptyList()
    if (allowedRawContactIds != null && allowedRawContactIds.isEmpty()) return emptyList()
    val result = LinkedHashSet<String>()
    contactIds.toList().chunked(200).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      runCatching {
        resolver.query(
          CommonDataKinds.Phone.CONTENT_URI,
          arrayOf(CommonDataKinds.Phone.NUMBER, CommonDataKinds.Phone.RAW_CONTACT_ID),
          "${CommonDataKinds.Phone.CONTACT_ID} IN ($placeholders)",
          args,
          null,
        )?.use { cursor ->
          while (cursor.moveToNext()) {
            val rawId = cursor.getLong(1)
            if (allowedRawContactIds != null && rawId !in allowedRawContactIds) continue
            val num = cursor.getString(0)?.trim().orEmpty()
            if (num.isNotEmpty()) result.add(num)
          }
        }
      }
    }
    return result.toList()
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

  fun queryPhonesByContact(allowedRawContactIds: Set<Long>? = null): Map<Long, List<String>> {
    val result = HashMap<Long, MutableList<String>>()
    resolver.query(
      CommonDataKinds.Phone.CONTENT_URI,
      arrayOf(
        CommonDataKinds.Phone.CONTACT_ID,
        CommonDataKinds.Phone.NUMBER,
        CommonDataKinds.Phone.IS_SUPER_PRIMARY,
        CommonDataKinds.Phone.RAW_CONTACT_ID,
      ),
      null,
      null,
      "${CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC, ${CommonDataKinds.Phone._ID} ASC",
    )?.use { cursor ->
      while (cursor.moveToNext()) {
        val rawContactId = cursor.getLong(3)
        if (allowedRawContactIds != null && rawContactId !in allowedRawContactIds) continue
        val contactId = cursor.getLong(0)
        val rawNumber = cursor.getString(1)?.trim().orEmpty()
        if (rawNumber.isNotEmpty()) {
          result.getOrPut(contactId) { mutableListOf() }.add(rawNumber)
        }
      }
    }
    return result
  }

  fun queryEmailsByContact(allowedRawContactIds: Set<Long>? = null): Map<Long, String> {
    val result = HashMap<Long, String>()
    resolver.query(
      CommonDataKinds.Email.CONTENT_URI,
      arrayOf(
        CommonDataKinds.Email.CONTACT_ID,
        CommonDataKinds.Email.ADDRESS,
        CommonDataKinds.Email.IS_PRIMARY,
        CommonDataKinds.Email.RAW_CONTACT_ID,
      ),
      null,
      null,
      "${CommonDataKinds.Email.IS_PRIMARY} DESC, ${CommonDataKinds.Email._ID} ASC",
    )?.use { cursor ->
      while (cursor.moveToNext()) {
        val rawContactId = cursor.getLong(3)
        if (allowedRawContactIds != null && rawContactId !in allowedRawContactIds) continue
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
    allowedContactIds: Set<Long>? = null,
    mixedOverrides: Map<Long, MixedContactOverride> = emptyMap(),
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
        if (allowedContactIds != null && contactId !in allowedContactIds) continue
        val lookupKey = cursor.getString(1).orEmpty()
        val mixed = mixedOverrides[contactId]
        // Never leak aggregate DISPLAY_NAME_PRIMARY from an excluded raw contact on mixed contacts.
        val rawName = if (mixed != null) {
          mixed.displayName?.trim().orEmpty()
        } else {
          cursor.getString(2)?.trim().orEmpty()
        }
        val starred = cursor.getInt(3) == 1
        val photoUri = if (mixed != null) {
          mixed.displayPhotoUri ?: if (mixed.hasAnyPhoto) cursor.getString(4) else null
        } else {
          cursor.getString(4)
        }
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
          primaryPhoneFormatted.ifEmpty {
            primaryEmail ?: AppLocaleManager.localizedContext(context).getString(R.string.call_unknown_number)
          }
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
