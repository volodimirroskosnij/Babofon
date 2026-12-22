package com.babofon.app.data.contacts

import android.Manifest
import android.accounts.AccountManager
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import androidx.core.content.ContextCompat
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room.withTransaction
import com.babofon.app.R
import com.babofon.app.core.common.AppBitmapCompat
import com.babofon.app.core.common.escapeSqlLike
import com.babofon.app.core.designsystem.ContactPhotoLoader
import com.babofon.app.core.model.ContactRowUi
import com.babofon.app.core.model.FavoriteContactUi
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.data.blocklist.BlockedNumbersSnapshot
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.local.AppDatabase
import com.babofon.app.data.local.BlockedContactDao
import com.babofon.app.data.local.ContactCacheDao
import com.babofon.app.data.local.ContactCacheEntity
import com.babofon.app.data.local.ContactPhoneDao
import com.babofon.app.data.local.ContactPhoneEntity
import com.babofon.app.feature.contacts.model.ContactAccount
import com.babofon.app.feature.contacts.model.ContactDetail
import com.babofon.app.feature.contacts.model.ContactDraft
import com.babofon.app.feature.contacts.model.EmailEntry
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneEntry
import com.babofon.app.feature.contacts.model.PhoneLabel
import com.babofon.app.feature.contacts.model.PhotoAction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContactsRepository @Inject constructor(
  @ApplicationContext private val context: Context,
  private val database: AppDatabase,
  private val contactCacheDao: ContactCacheDao,
  private val contactPhoneDao: ContactPhoneDao,
  private val blockedContactDao: BlockedContactDao,
  private val blocklistRepository: BlocklistRepository,
  private val normalizer: PhoneNumberNormalizer,
) {
  private val resolver: ContentResolver = context.contentResolver
  private val syncMetaPrefs by lazy { context.getSharedPreferences("contacts_sync_meta", Context.MODE_PRIVATE) }
  private val syncMutex = Mutex()
  private val syncScope = CoroutineScope(
    SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> },
  )

  @Volatile
  private var observerStarted = false

  private val _contactCacheRevision = MutableStateFlow(0L)
  val contactCacheRevision: StateFlow<Long> = _contactCacheRevision.asStateFlow()

  private fun hasReadContacts(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

  private fun hasWriteContacts(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED

  @OptIn(FlowPreview::class)
  fun ensureObserverStarted() {
    blocklistRepository.ensureKeysObserverStarted()
    if (observerStarted || !hasReadContacts()) return
    synchronized(this) {
      if (observerStarted || !hasReadContacts()) return
      observerStarted = true
      syncScope.launch {
        syncFromSystem()
        syncBlockedContacts(blocklistRepository.blockedSnapshotFlow.value)
        observeSystemChanges()
          .debounce(400L)
          .collect { syncFromSystem() }
      }
      syncScope.launch {
        combine(
          blocklistRepository.blockedSnapshotFlow,
          _contactCacheRevision,
        ) { snapshot, _ -> snapshot }
          .debounce(80L)
          .collect { snapshot -> syncBlockedContacts(snapshot) }
      }
    }
  }

  private suspend fun syncBlockedContacts(snapshot: BlockedNumbersSnapshot) = withContext(Dispatchers.IO) {
    runCatching {
      val blockedIds = if (snapshot.keys.isEmpty()) {
        emptySet()
      } else {
        val ids = HashSet<Long>()
        snapshot.keys.toList().chunked(400).forEach { chunk ->
          contactPhoneDao.findByComparisonKeys(chunk).forEach { entry ->
            if (blocklistRepository.isPrecomputedBlocked(snapshot, entry.comparisonKey, entry.e164)) {
              ids.add(entry.contactId)
            }
          }
        }
        ids
      }
      val existingIds = blockedContactDao.getAllIds().toHashSet()
      if (existingIds != blockedIds) {
        blockedContactDao.replaceAll(blockedIds)
      }
    }
  }

  suspend fun getAllVisibleContactIds(query: String): List<Long> = withContext(Dispatchers.IO) {
    ensureObserverStarted()
    val trimmed = query.trim()
    if (trimmed.isEmpty()) {
      contactCacheDao.getVisibleContactIds()
    } else {
      val textLike = "%${escapeSqlLike(trimmed.lowercase(Locale.getDefault()))}%"
      val digitsOnly = trimmed.filter { it.isDigit() }
      val digitLike = if (digitsOnly.isNotEmpty()) "%${escapeSqlLike(digitsOnly)}%" else ""
      contactCacheDao.searchVisibleContactIds(textLike = textLike, digitLike = digitLike)
    }
  }

  suspend fun getPhoneNumbersForContacts(contactIds: Set<Long>): List<String> = withContext(Dispatchers.IO) {
    if (contactIds.isEmpty() || !hasReadContacts()) return@withContext emptyList()
    val result = LinkedHashSet<String>()
    contactIds.toList().chunked(200).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      runCatching {
        resolver.query(
          CommonDataKinds.Phone.CONTENT_URI,
          arrayOf(CommonDataKinds.Phone.NUMBER),
          "${CommonDataKinds.Phone.CONTACT_ID} IN ($placeholders)",
          args,
          null,
        )?.use { cursor ->
          while (cursor.moveToNext()) {
            val num = cursor.getString(0)?.trim().orEmpty()
            if (num.isNotEmpty()) result.add(num)
          }
        }
      }
    }
    result.toList()
  }

  fun observePagedContacts(query: String): Flow<PagingData<ContactRowUi>> {
    ensureObserverStarted()
    val trimmed = query.trim()
    return Pager(
      config = PagingConfig(
        pageSize = 80,
        initialLoadSize = 100,
        prefetchDistance = 30,
        enablePlaceholders = false,
      ),
      pagingSourceFactory = {
        if (trimmed.isEmpty()) {
          contactCacheDao.pagingAll()
        } else {
          val textLike = "%${escapeSqlLike(trimmed.lowercase(Locale.getDefault()))}%"
          val digitsOnly = trimmed.filter { it.isDigit() }
          val digitLike = if (digitsOnly.isNotEmpty()) "%${escapeSqlLike(digitsOnly)}%" else ""
          contactCacheDao.pagingSearch(textLike = textLike, digitLike = digitLike)
        }
      },
    ).flow.map { pagingData ->
      pagingData.map { entity ->
        ContactRowUi(
          id = entity.contactId,
          displayName = entity.displayName,
          phoneNumber = entity.primaryPhone,
          primaryEmail = entity.primaryEmail,
          sectionLetter = entity.sectionLetter,
          photoUri = entity.photoUri,
        )
      }
    }
  }

  fun observeFavorites(): Flow<List<FavoriteContactUi>> {
    ensureObserverStarted()
    return contactCacheDao.observeFavorites().map { list ->
      list.map { entity ->
        FavoriteContactUi(
          id = entity.contactId,
          displayName = entity.displayName,
          phoneNumber = entity.primaryPhone,
          photoUri = entity.photoUri,
        )
      }
    }.distinctUntilChanged()
  }

  suspend fun searchDialpadContacts(digits: String): List<ContactRowUi> = withContext(Dispatchers.IO) {
    ensureObserverStarted()
    val cleanDigits = digits.filter { it.isDigit() }
    if (cleanDigits.isEmpty()) return@withContext emptyList()
    contactCacheDao.searchDialpadT9("%${escapeSqlLike(cleanDigits)}%").map { entity ->
      ContactRowUi(
        id = entity.contactId,
        displayName = entity.displayName,
        phoneNumber = entity.primaryPhone,
        primaryEmail = entity.primaryEmail,
        sectionLetter = entity.sectionLetter,
        photoUri = entity.photoUri,
      )
    }
  }

  suspend fun findContactByPhone(rawNumber: String): ContactPhoneEntity? = withContext(Dispatchers.IO) {
    ensureObserverStarted()
    val region = normalizer.defaultRegion()
    val key = normalizer.comparisonKey(rawNumber, region)
    if (key.isEmpty()) return@withContext null
    val queryE164 = normalizer.normalizeToE164(rawNumber, region)
    val candidates = contactPhoneDao.findByComparisonKeys(listOf(key))
    pickBestPhoneMatch(candidates, queryE164)
  }

  /**
   * Checks whether an incoming caller matches any saved contact (Room cache + live PhoneLookup fallback).
   * Returns `true` when READ_CONTACTS is missing so silent-unknown filtering fails safe.
   */
  suspend fun checkIncomingCallerKnown(rawNumber: String): Pair<Boolean, ContactPhoneEntity?> =
    withContext(Dispatchers.IO) {
      if (!hasReadContacts()) return@withContext true to null
      val clean = rawNumber.trim()
      if (clean.isEmpty()) return@withContext false to null

      val cached = findContactByPhone(clean)
      if (cached != null) return@withContext true to cached

      val liveMatch = lookupSystemContactByPhone(clean)
      if (liveMatch != null) return@withContext true to liveMatch
      false to null
    }

  private fun lookupSystemContactByPhone(rawNumber: String): ContactPhoneEntity? = runCatching {
    val lookupUri = Uri.withAppendedPath(
      ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
      Uri.encode(rawNumber),
    )
    resolver.query(
      lookupUri,
      arrayOf(
        ContactsContract.PhoneLookup.CONTACT_ID,
        ContactsContract.PhoneLookup.DISPLAY_NAME,
        ContactsContract.PhoneLookup.PHOTO_URI,
        ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
      ),
      null,
      null,
      null,
    )?.use { cursor ->
      if (!cursor.moveToFirst()) return@use null
      val contactId = cursor.getLong(0)
      val name = cursor.getString(1)?.trim().orEmpty()
      val photo = cursor.getString(2)?.takeIf { it.isNotBlank() }
        ?: cursor.getString(3)?.takeIf { it.isNotBlank() }
      val analyzed = normalizer.analyze(rawNumber)
      ContactPhoneEntity(
        contactId = contactId,
        rawNumber = rawNumber,
        e164 = analyzed.e164,
        comparisonKey = analyzed.comparisonKey,
        displayName = name.ifBlank { analyzed.formatted.ifBlank { rawNumber } },
        photoUri = photo,
      )
    }
  }.getOrNull()

  suspend fun findContactsForRawNumbers(rawNumbers: List<String>): Map<String, ContactPhoneEntity> =
    withContext(Dispatchers.IO) {
      ensureObserverStarted()
      if (rawNumbers.isEmpty()) return@withContext emptyMap()
      val region = normalizer.defaultRegion()
      val uniqueRaw = rawNumbers.filter { it.isNotBlank() }.distinct()
      val keyByRaw = HashMap<String, String>(uniqueRaw.size)
      val e164ByRaw = HashMap<String, String>(uniqueRaw.size)
      val keys = HashSet<String>(uniqueRaw.size)
      for (raw in uniqueRaw) {
        val key = normalizer.comparisonKey(raw, region)
        if (key.isNotEmpty()) {
          keyByRaw[raw] = key
          e164ByRaw[raw] = normalizer.normalizeToE164(raw, region)
          keys += key
        }
      }
      if (keys.isEmpty()) return@withContext emptyMap()

      val candidatesByKey = HashMap<String, MutableList<ContactPhoneEntity>>(keys.size)
      keys.toList().chunked(400).forEach { chunk ->
        contactPhoneDao.findByComparisonKeys(chunk).forEach { entry ->
          candidatesByKey.getOrPut(entry.comparisonKey) { mutableListOf() }.add(entry)
        }
      }

      val result = HashMap<String, ContactPhoneEntity>(keyByRaw.size)
      for ((raw, key) in keyByRaw) {
        val candidates = candidatesByKey[key] ?: continue
        val match = pickBestPhoneMatch(candidates, e164ByRaw[raw].orEmpty())
        if (match != null) {
          result[raw] = match
        }
      }
      result
    }

  private fun pickBestPhoneMatch(
    candidates: List<ContactPhoneEntity>,
    queryE164: String,
  ): ContactPhoneEntity? {
    if (candidates.isEmpty()) return null
    if (queryE164.startsWith("+")) {
      candidates.firstOrNull { it.e164 == queryE164 }?.let { return it }
    }
    return candidates.firstOrNull { candidate ->
      !normalizer.hasConflictingE164(queryE164, candidate.e164)
    }
  }

  suspend fun getContactHighResPhotoUri(contactId: Long): String? = withContext(Dispatchers.IO) {
    if (!hasReadContacts()) return@withContext null
    runCatching {
      resolver.query(
        ContactsContract.Contacts.CONTENT_URI,
        arrayOf(
          ContactsContract.Contacts.PHOTO_URI,
          ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
        ),
        "${ContactsContract.Contacts._ID} = ?",
        arrayOf(contactId.toString()),
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          cursor.getString(0)?.takeIf { it.isNotBlank() }
            ?: cursor.getString(1)?.takeIf { it.isNotBlank() }
        } else {
          null
        }
      }
    }.getOrNull()
  }

  suspend fun findNumbersMatchingDigits(digits: String): List<String> = withContext(Dispatchers.IO) {
    ensureObserverStarted()
    val cleanDigits = digits.filter { it.isDigit() }
    if (cleanDigits.isEmpty()) return@withContext emptyList()
    val ids = contactCacheDao.searchDialpadT9("%${escapeSqlLike(cleanDigits)}%").map { it.contactId }
    if (ids.isEmpty()) return@withContext emptyList()
    contactPhoneDao.getRawNumbersForContacts(ids)
  }

  suspend fun findNumbersMatchingName(query: String): List<String> = withContext(Dispatchers.IO) {
    ensureObserverStarted()
    val trimmed = query.trim().lowercase(Locale.getDefault())
    if (trimmed.isEmpty()) return@withContext emptyList()
    val ids = contactCacheDao.findContactIdsByName("%${escapeSqlLike(trimmed)}%")
    if (ids.isEmpty()) return@withContext emptyList()
    contactPhoneDao.getRawNumbersForContacts(ids)
  }

  suspend fun syncFromSystem() = withContext(Dispatchers.IO) {
    if (!hasReadContacts()) return@withContext
    syncMutex.withLock {
      runCatching {
        val region = normalizer.defaultRegion()
        val regionLocaleKey = "$region|${Locale.getDefault().toLanguageTag()}"
        val lastLocaleKey = syncMetaPrefs.getString("locale_region_key", null)
        val regionOrLocaleChanged = lastLocaleKey != regionLocaleKey

        val existingContacts = contactCacheDao.getAllContacts()
        val existingById = existingContacts.associateBy { it.contactId }
        val existingPhoneCounts = contactPhoneDao.getPhoneCountsByContact()
          .associate { it.contactId to it.phoneCount }
        val phonesTableEmpty = existingPhoneCounts.isEmpty()

        val phonesByContact = queryPhonesByContact()
        val emailsByContact = queryEmailsByContact()
        val reusedIds = HashSet<Long>(existingById.size)
        val allowSkip = !regionOrLocaleChanged && !phonesTableEmpty
        val entities = queryContacts(
          phonesByContact = phonesByContact,
          emailsByContact = emailsByContact,
          region = region,
          existingById = existingById,
          existingPhoneCounts = existingPhoneCounts,
          allowSkip = allowSkip,
          reusedIdsOut = reusedIds,
        )

        val entitiesById = entities.associateBy { it.contactId }
        val phoneEntitiesByContact = HashMap<Long, List<ContactPhoneEntity>>(entities.size - reusedIds.size)
        for ((contactId, numbers) in phonesByContact) {
          if (contactId in reusedIds) continue
          val parent = entitiesById[contactId] ?: continue
          val list = numbers.mapNotNull { raw ->
            val analyzed = normalizer.analyze(raw, region)
            if (analyzed.comparisonKey.isEmpty()) return@mapNotNull null
            ContactPhoneEntity(
              contactId = contactId,
              rawNumber = raw,
              e164 = analyzed.e164,
              comparisonKey = analyzed.comparisonKey,
              displayName = parent.displayName,
              photoUri = parent.photoUri,
            )
          }
          if (list.isNotEmpty()) {
            phoneEntitiesByContact[contactId] = list
          }
        }
        val systemIds = entities.mapTo(HashSet(entities.size)) { it.contactId }
        var didMutate = false
        val invalidatedPhotoUris = ArrayList<String>()

        database.withTransaction {
          val deletedIds = existingContacts.map { it.contactId }.filterNot { it in systemIds }
          val changedEntities = entities.filter { entity ->
            if (entity.contactId in reusedIds) return@filter false
            val prev = existingById[entity.contactId]
            prev == null || prev != entity
          }

          val needFullPhoneSeed = phoneEntitiesByContact.isNotEmpty() && phonesTableEmpty
          if (deletedIds.isEmpty() && changedEntities.isEmpty() && !needFullPhoneSeed) {
            return@withTransaction
          }

          didMutate = true
          deletedIds.forEach { existingById[it]?.photoUri?.let(invalidatedPhotoUris::add) }
          changedEntities.forEach { updated ->
            val oldUri = existingById[updated.contactId]?.photoUri
            oldUri?.let(invalidatedPhotoUris::add)
            updated.photoUri?.let(invalidatedPhotoUris::add)
          }

          if (deletedIds.isNotEmpty()) {
            deletedIds.chunked(500).forEach { contactCacheDao.deleteByIds(it) }
          }
          if (changedEntities.isNotEmpty()) {
            changedEntities.chunked(250).forEach { contactCacheDao.upsertAll(it) }
          }

          if (needFullPhoneSeed) {
            contactPhoneDao.clearAll()
            val allPhones = phoneEntitiesByContact.values.flatten()
            if (allPhones.isNotEmpty()) {
              allPhones.chunked(250).forEach { contactPhoneDao.insertAll(it) }
            }
          } else {
            val phoneRefreshIds = (deletedIds + changedEntities.map { it.contactId }).distinct()
            if (phoneRefreshIds.isNotEmpty()) {
              phoneRefreshIds.chunked(500).forEach { contactPhoneDao.deleteByContactIds(it) }
              val updatedPhones = changedEntities.flatMap { phoneEntitiesByContact[it.contactId].orEmpty() }
              if (updatedPhones.isNotEmpty()) {
                updatedPhones.chunked(250).forEach { contactPhoneDao.insertAll(it) }
              }
            }
          }
        }
        if (regionOrLocaleChanged) {
          syncMetaPrefs.edit().putString("locale_region_key", regionLocaleKey).apply()
        }
        if (invalidatedPhotoUris.size > 30) {
          ContactPhotoLoader.clear()
        } else {
          invalidatedPhotoUris.forEach { ContactPhotoLoader.invalidate(it) }
        }
        if (didMutate) {
          _contactCacheRevision.update { it + 1L }
        }
      }
    }
  }

  suspend fun getContactDetails(contactId: Long, forEdit: Boolean = false): ContactDetail? =
    withContext(Dispatchers.IO) {
      if (!hasReadContacts()) return@withContext null
      var lookupKey = ""
      var displayName = ""
      var photoUri: String? = null
      var isFavorite = false

      val found = runCatching {
        resolver.query(
          ContactsContract.Contacts.CONTENT_URI,
          arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.LOOKUP_KEY,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
            ContactsContract.Contacts.PHOTO_URI,
            ContactsContract.Contacts.STARRED,
          ),
          "${ContactsContract.Contacts._ID} = ?",
          arrayOf(contactId.toString()),
          null,
        )?.use { cursor ->
          if (!cursor.moveToFirst()) return@use false
          lookupKey = cursor.getString(1).orEmpty()
          displayName = cursor.getString(2).orEmpty()
          photoUri = cursor.getString(3)
          isFavorite = cursor.getInt(4) == 1
          true
        } ?: false
      }.getOrDefault(false)

      if (!found) return@withContext null

      val primaryRaw = findPrimaryWritableRawContact(contactId)
      var structuredNameDataId: Long? = null
      var firstName = ""
      var lastName = ""
      val phones = mutableListOf<PhoneEntry>()
      val emails = mutableListOf<EmailEntry>()
      var addressDataId: Long? = null
      var address = ""
      var birthdayDataId: Long? = null
      var birthday = ""
      var noteDataId: Long? = null
      var note = ""
      val replacedPhoneIds = mutableListOf<Long>()
      val replacedEmailIds = mutableListOf<Long>()
      val region = normalizer.defaultRegion()

      val dataSelection = if (forEdit && primaryRaw != null) {
        "${ContactsContract.Data.RAW_CONTACT_ID} = ?"
      } else {
        "${ContactsContract.Data.CONTACT_ID} = ?"
      }
      val dataSelectionArgs = if (forEdit && primaryRaw != null) {
        arrayOf(primaryRaw.rawContactId.toString())
      } else {
        arrayOf(contactId.toString())
      }

      runCatching {
        resolver.query(
          ContactsContract.Data.CONTENT_URI,
          arrayOf(
            ContactsContract.Data._ID,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DATA1,
            ContactsContract.Data.DATA2,
            ContactsContract.Data.DATA3,
          ),
          dataSelection,
          dataSelectionArgs,
          "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, ${ContactsContract.Data._ID} ASC",
        )?.use { cursor ->
          while (cursor.moveToNext()) {
            val dataId = cursor.getLong(0)
            val mime = cursor.getString(1) ?: continue
            val data1 = cursor.getString(2).orEmpty()
            when (mime) {
              CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE -> {
                if (structuredNameDataId == null) {
                  structuredNameDataId = dataId
                  val rawFirst = cursor.getString(3).orEmpty()
                  val rawLast = cursor.getString(4).orEmpty()
                  if (forEdit && rawFirst.isBlank() && rawLast.isBlank() && data1.isNotBlank()) {
                    firstName = data1.trim()
                    lastName = ""
                  } else {
                    firstName = rawFirst
                    lastName = rawLast
                  }
                }
              }
              CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
                if (data1.isNotBlank()) {
                  val type = cursor.getInt(3)
                  val custom = if (type == CommonDataKinds.Phone.TYPE_CUSTOM) {
                    cursor.getString(4)?.takeIf { it.isNotBlank() }
                  } else {
                    null
                  }
                  val formatted = if (forEdit) data1.trim() else normalizer.formatForDisplay(data1, region)
                  val candKey = normalizer.comparisonKey(data1, region)
                  val candE164 = normalizer.normalizeToE164(data1, region)
                  val isDup = if (forEdit) {
                    phones.any { it.number.trim() == data1.trim() && it.androidType == type && it.customLabel == custom }
                  } else {
                    phones.any { existing ->
                      normalizer.comparisonKey(existing.number, region) == candKey &&
                        !normalizer.hasConflictingE164(normalizer.normalizeToE164(existing.number, region), candE164)
                    }
                  }
                  if (forEdit) {
                    replacedPhoneIds.add(dataId)
                  }
                  if (!isDup) {
                    phones.add(
                      PhoneEntry(
                        number = formatted,
                        label = PhoneLabel.fromAndroidType(type),
                        customLabel = custom,
                        androidType = type,
                      ),
                    )
                  }
                }
              }
              CommonDataKinds.Email.CONTENT_ITEM_TYPE -> {
                if (data1.isNotBlank()) {
                  val type = cursor.getInt(3)
                  val custom = if (type == CommonDataKinds.Email.TYPE_CUSTOM) {
                    cursor.getString(4)?.takeIf { it.isNotBlank() }
                  } else {
                    null
                  }
                  if (forEdit) {
                    replacedEmailIds.add(dataId)
                  }
                  if (emails.none { it.address.equals(data1, ignoreCase = true) }) {
                    emails.add(
                      EmailEntry(
                        address = data1,
                        label = EmailLabel.fromAndroidType(type),
                        customLabel = custom,
                        androidType = type,
                      ),
                    )
                  }
                }
              }
              CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE -> {
                if (addressDataId == null && data1.isNotBlank()) {
                  addressDataId = dataId
                  address = data1
                }
              }
              CommonDataKinds.Event.CONTENT_ITEM_TYPE -> {
                val type = cursor.getInt(3)
                if (birthdayDataId == null && type == CommonDataKinds.Event.TYPE_BIRTHDAY && data1.isNotBlank()) {
                  birthdayDataId = dataId
                  birthday = data1
                }
              }
              CommonDataKinds.Note.CONTENT_ITEM_TYPE -> {
                if (noteDataId == null && data1.isNotBlank()) {
                  noteDataId = dataId
                  note = data1
                }
              }
            }
          }
        }
      }

      ContactDetail(
        contactId = contactId,
        lookupKey = lookupKey,
        displayName = displayName.ifBlank {
          listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
        }.ifBlank { phones.firstOrNull()?.number ?: emails.firstOrNull()?.address.orEmpty() },
        firstName = firstName,
        lastName = lastName,
        photoUri = photoUri,
        isFavorite = isFavorite,
        phones = phones,
        emails = emails,
        address = address,
        birthday = birthday,
        note = note,
        account = primaryRaw?.let { ContactAccount(it.accountName, it.accountType) }
          ?: ContactAccount(null, null),
        structuredNameDataId = structuredNameDataId,
        addressDataId = addressDataId,
        birthdayDataId = birthdayDataId,
        noteDataId = noteDataId,
        replacedPhoneDataIds = replacedPhoneIds,
        replacedEmailDataIds = replacedEmailIds,
      )
    }

  suspend fun getAllContactDetails(): List<ContactDetail> = withContext(Dispatchers.IO) {
    if (!hasReadContacts()) return@withContext emptyList()
    val region = normalizer.defaultRegion()
    val accountsByContact = queryPrimaryAccountsByContact()

    class MutableBuilder(
      val contactId: Long,
      val lookupKey: String,
      val displayName: String,
      val photoUri: String?,
      val isFavorite: Boolean,
    ) {
      var firstName: String = ""
      var lastName: String = ""
      val phones = mutableListOf<PhoneEntry>()
      val emails = mutableListOf<EmailEntry>()
      var address: String = ""
      var birthday: String = ""
      var note: String = ""
    }

    val builders = LinkedHashMap<Long, MutableBuilder>()
    runCatching {
      resolver.query(
        ContactsContract.Contacts.CONTENT_URI,
        arrayOf(
          ContactsContract.Contacts._ID,
          ContactsContract.Contacts.LOOKUP_KEY,
          ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
          ContactsContract.Contacts.PHOTO_URI,
          ContactsContract.Contacts.STARRED,
        ),
        null,
        null,
        null,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val id = cursor.getLong(0)
          builders[id] = MutableBuilder(
            contactId = id,
            lookupKey = cursor.getString(1).orEmpty(),
            displayName = cursor.getString(2).orEmpty(),
            photoUri = cursor.getString(3),
            isFavorite = cursor.getInt(4) == 1,
          )
        }
      }
    }
    if (builders.isEmpty()) return@withContext emptyList()

    runCatching {
      resolver.query(
        ContactsContract.Data.CONTENT_URI,
        arrayOf(
          ContactsContract.Data.CONTACT_ID,
          ContactsContract.Data.MIMETYPE,
          ContactsContract.Data.DATA1,
          ContactsContract.Data.DATA2,
          ContactsContract.Data.DATA3,
        ),
        null,
        null,
        "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, ${ContactsContract.Data._ID} ASC",
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val cid = cursor.getLong(0)
          val b = builders[cid] ?: continue
          val mime = cursor.getString(1) ?: continue
          val data1 = cursor.getString(2).orEmpty()
          when (mime) {
            CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE -> {
              if (b.firstName.isEmpty() && b.lastName.isEmpty()) {
                b.firstName = cursor.getString(3).orEmpty()
                b.lastName = cursor.getString(4).orEmpty()
              }
            }
            CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
              if (data1.isNotBlank()) {
                val type = cursor.getInt(3)
                val custom = if (type == CommonDataKinds.Phone.TYPE_CUSTOM) {
                  cursor.getString(4)?.takeIf { it.isNotBlank() }
                } else {
                  null
                }
                val formatted = normalizer.formatForDisplay(data1, region)
                val candKey = normalizer.comparisonKey(data1, region)
                val candE164 = normalizer.normalizeToE164(data1, region)
                val isDup = b.phones.any { existing ->
                  normalizer.comparisonKey(existing.number, region) == candKey &&
                    !normalizer.hasConflictingE164(normalizer.normalizeToE164(existing.number, region), candE164)
                }
                if (!isDup) {
                  b.phones.add(
                    PhoneEntry(
                      number = formatted,
                      label = PhoneLabel.fromAndroidType(type),
                      customLabel = custom,
                      androidType = type,
                    ),
                  )
                }
              }
            }
            CommonDataKinds.Email.CONTENT_ITEM_TYPE -> {
              if (data1.isNotBlank() && b.emails.none { it.address.equals(data1, ignoreCase = true) }) {
                val type = cursor.getInt(3)
                val custom = if (type == CommonDataKinds.Email.TYPE_CUSTOM) {
                  cursor.getString(4)?.takeIf { it.isNotBlank() }
                } else {
                  null
                }
                b.emails.add(
                  EmailEntry(
                    address = data1,
                    label = EmailLabel.fromAndroidType(type),
                    customLabel = custom,
                    androidType = type,
                  ),
                )
              }
            }
            CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE -> {
              if (b.address.isEmpty() && data1.isNotBlank()) b.address = data1
            }
            CommonDataKinds.Event.CONTENT_ITEM_TYPE -> {
              val type = cursor.getInt(3)
              if (b.birthday.isEmpty() && type == CommonDataKinds.Event.TYPE_BIRTHDAY && data1.isNotBlank()) {
                b.birthday = data1
              }
            }
            CommonDataKinds.Note.CONTENT_ITEM_TYPE -> {
              if (b.note.isEmpty() && data1.isNotBlank()) b.note = data1
            }
          }
        }
      }
    }

    builders.values.map { b ->
      ContactDetail(
        contactId = b.contactId,
        lookupKey = b.lookupKey,
        displayName = b.displayName.ifBlank {
          listOf(b.firstName, b.lastName).filter { it.isNotBlank() }.joinToString(" ")
        }.ifBlank { b.phones.firstOrNull()?.number ?: b.emails.firstOrNull()?.address.orEmpty() },
        firstName = b.firstName,
        lastName = b.lastName,
        photoUri = b.photoUri,
        isFavorite = b.isFavorite,
        phones = b.phones,
        emails = b.emails,
        address = b.address,
        birthday = b.birthday,
        note = b.note,
        account = accountsByContact[b.contactId] ?: ContactAccount(null, null),
      )
    }
  }

  suspend fun toggleFavorite(contactId: Long, favorite: Boolean): Boolean = withContext(Dispatchers.IO) {
    if (!hasWriteContacts()) return@withContext false
    val updated = runCatching {
      val values = ContentValues().apply {
        put(ContactsContract.Contacts.STARRED, if (favorite) 1 else 0)
      }
      resolver.update(
        ContactsContract.Contacts.CONTENT_URI,
        values,
        "${ContactsContract.Contacts._ID} = ?",
        arrayOf(contactId.toString()),
      ) > 0
    }.getOrDefault(false)
    if (updated) {
      contactCacheDao.updateFavorite(contactId, favorite)
      _contactCacheRevision.update { it + 1L }
    }
    updated
  }

  suspend fun deleteContact(contactId: Long, lookupKey: String): Boolean = withContext(Dispatchers.IO) {
    if (!hasWriteContacts()) return@withContext false
    val lookupUri = if (lookupKey.isNotBlank()) {
      ContactsContract.Contacts.getLookupUri(contactId, lookupKey)
    } else {
      ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
    }
    val deleted = if (lookupUri != null) {
      runCatching { resolver.delete(lookupUri, null, null) > 0 }.getOrDefault(false)
    } else {
      false
    }
    if (deleted) {
      database.withTransaction {
        contactCacheDao.deleteById(contactId)
        contactPhoneDao.deleteByContactId(contactId)
      }
      _contactCacheRevision.update { it + 1L }
    }
    deleted
  }

  suspend fun setContactsFavorite(contactIds: Set<Long>, favorite: Boolean): Boolean = withContext(Dispatchers.IO) {
    if (contactIds.isEmpty() || !hasWriteContacts()) return@withContext false
    val values = ContentValues().apply {
      put(ContactsContract.Contacts.STARRED, if (favorite) 1 else 0)
    }
    var updatedRows = 0
    contactIds.toList().chunked(200).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      val updated = runCatching {
        resolver.update(
          ContactsContract.Contacts.CONTENT_URI,
          values,
          "${ContactsContract.Contacts._ID} IN ($placeholders)",
          args,
        )
      }.getOrDefault(0)
      if (updated > 0) {
        updatedRows += updated
        contactCacheDao.updateFavorites(chunk, favorite)
      }
    }
    if (updatedRows > 0) {
      _contactCacheRevision.update { it + 1L }
    }
    updatedRows > 0
  }

  suspend fun deleteContacts(contactIds: Set<Long>): Int = withContext(Dispatchers.IO) {
    if (contactIds.isEmpty() || !hasWriteContacts()) return@withContext 0
    var removedCount = 0
    val removedIds = ArrayList<Long>(contactIds.size)
    contactIds.toList().chunked(150).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      val rawDeleted = runCatching {
        resolver.delete(
          ContactsContract.RawContacts.CONTENT_URI,
          "${ContactsContract.RawContacts.CONTACT_ID} IN ($placeholders)",
          args,
        )
      }.getOrDefault(0)
      if (rawDeleted > 0) {
        val remaining = HashSet<Long>()
        runCatching {
          resolver.query(
            ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(ContactsContract.RawContacts.CONTACT_ID),
            "${ContactsContract.RawContacts.CONTACT_ID} IN ($placeholders) AND ${ContactsContract.RawContacts.DELETED} = 0",
            args,
            null,
          )?.use { cursor ->
            while (cursor.moveToNext()) {
              remaining.add(cursor.getLong(0))
            }
          }
        }.onSuccess {
          chunk.forEach { cid -> if (cid !in remaining) removedIds.add(cid) }
        }.onFailure {
          removedIds.addAll(chunk)
        }
      }
    }
    if (removedIds.isNotEmpty()) {
      database.withTransaction {
        removedIds.chunked(500).forEach { chunk ->
          contactCacheDao.deleteByIds(chunk)
          contactPhoneDao.deleteByContactIds(chunk)
        }
      }
      _contactCacheRevision.update { it + 1L }
      syncFromSystem()
      removedCount = removedIds.size
    }
    removedCount
  }

  suspend fun createContact(draft: ContactDraft, syncAfter: Boolean = true): Long? = withContext(Dispatchers.IO) {
    if (!hasWriteContacts()) return@withContext null
    val photoBytes = resolveReplacementPhotoBytes(draft)
    val ops = ArrayList<ContentProviderOperation>()
    val rawContactIndex = 0
    ops.add(
      ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
        .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, draft.account.accountName)
        .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, draft.account.accountType)
        .build(),
    )

    appendDraftInsertOperations(
      ops = ops,
      rawContactBackRefIndex = rawContactIndex,
      rawContactId = null,
      draft = draft,
      includeStructuredName = true,
      replacementPhotoBytes = photoBytes,
    )

    val results = runCatching {
      resolver.applyBatch(ContactsContract.AUTHORITY, ops)
    }.getOrNull() ?: return@withContext null
    cleanupTempCroppedPhoto(draft.photoUri)
    val rawUri = results.firstOrNull()?.uri
    val rawId = rawUri?.let { ContentUris.parseId(it) }
    val contactId = rawId?.let { lookupContactIdForRaw(it) }
    if (syncAfter) {
      syncFromSystem()
    }
    contactId
  }

  suspend fun updateContact(contactId: Long, draft: ContactDraft): Boolean = withContext(Dispatchers.IO) {
    if (!hasWriteContacts()) return@withContext false
    val replacementPhotoBytes = resolveReplacementPhotoBytes(draft)
    val writableRaw = findPrimaryWritableRawContact(contactId)
    if (writableRaw == null) {
      val existingRawId = findAnyRawContactId(contactId)
      val ops = ArrayList<ContentProviderOperation>()
      ops.add(
        ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
          .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, draft.account.accountName)
          .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, draft.account.accountType)
          .build(),
      )
      appendDraftInsertOperations(
        ops = ops,
        rawContactBackRefIndex = 0,
        rawContactId = null,
        draft = draft,
        includeStructuredName = true,
        replacementPhotoBytes = replacementPhotoBytes,
      )
      val results = runCatching { resolver.applyBatch(ContactsContract.AUTHORITY, ops) }.getOrNull()
        ?: return@withContext false
      cleanupTempCroppedPhoto(draft.photoUri)
      val newRawId = results.firstOrNull()?.uri?.let { ContentUris.parseId(it) }
      if (newRawId != null && existingRawId != null) {
        val aggOps = arrayListOf(
          ContentProviderOperation.newUpdate(ContactsContract.AggregationExceptions.CONTENT_URI)
            .withValue(
              ContactsContract.AggregationExceptions.TYPE,
              ContactsContract.AggregationExceptions.TYPE_KEEP_TOGETHER,
            )
            .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID1, existingRawId)
            .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID2, newRawId)
            .build(),
        )
        runCatching { resolver.applyBatch(ContactsContract.AUTHORITY, aggOps) }
      }
      ContactPhotoLoader.clear()
      syncFromSystem()
      newRawId != null
    } else {
      val ops = ArrayList<ContentProviderOperation>()
      val rawIdStr = writableRaw.rawContactId.toString()

      val nameDataId = draft.structuredNameDataId ?: findFirstDataId(
        rawContactId = writableRaw.rawContactId,
        mimetype = CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
      )
      val hasNameText = draft.firstName.isNotBlank() || draft.lastName.isNotBlank()
      if (nameDataId != null) {
        if (hasNameText) {
          ops.add(
            ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
              .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(nameDataId.toString()))
              .withValue(CommonDataKinds.StructuredName.DISPLAY_NAME, null)
              .withValue(CommonDataKinds.StructuredName.GIVEN_NAME, draft.firstName.trim())
              .withValue(CommonDataKinds.StructuredName.FAMILY_NAME, draft.lastName.trim())
              .build(),
          )
        } else {
          ops.add(
            ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
              .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(nameDataId.toString()))
              .build(),
          )
        }
      }

      val dataIdsToDelete = buildList {
        addAll(draft.replacedPhoneDataIds)
        addAll(draft.replacedEmailDataIds)
        draft.addressDataId?.let(::add)
        draft.birthdayDataId?.let(::add)
        draft.noteDataId?.let(::add)
      }.distinct()

      dataIdsToDelete.chunked(400).forEach { chunk ->
        val placeholders = chunk.joinToString(",") { "?" }
        ops.add(
          ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
            .withSelection(
              "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data._ID} IN ($placeholders)",
              arrayOf(rawIdStr, *chunk.map { it.toString() }.toTypedArray()),
            )
            .build(),
        )
      }

      val shouldReplacePhoto = draft.photoAction == PhotoAction.REMOVE ||
        (draft.photoAction == PhotoAction.REPLACE && replacementPhotoBytes != null)
      if (shouldReplacePhoto) {
        ops.add(
          ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
            .withSelection(
              "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
              arrayOf(rawIdStr, CommonDataKinds.Photo.CONTENT_ITEM_TYPE),
            )
            .build(),
        )
      }

      appendDraftInsertOperations(
        ops = ops,
        rawContactBackRefIndex = null,
        rawContactId = writableRaw.rawContactId,
        draft = draft,
        includeStructuredName = nameDataId == null && hasNameText,
        replacementPhotoBytes = replacementPhotoBytes,
      )

      val ok = runCatching {
        resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        true
      }.getOrDefault(false)
      if (ok) {
        cleanupTempCroppedPhoto(draft.photoUri)
        if (shouldReplacePhoto) {
          ContactPhotoLoader.clear()
        }
        syncFromSystem()
      }
      ok
    }
  }

  suspend fun getWritableAccounts(): List<ContactAccount> = withContext(Dispatchers.IO) {
    val result = LinkedHashSet<ContactAccount>()
    result.add(ContactAccount(accountName = null, accountType = null))
    if (!hasReadContacts()) return@withContext result.toList()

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

    result.toList()
  }

  private fun resolveReplacementPhotoBytes(draft: ContactDraft): ByteArray? =
    if (draft.photoAction == PhotoAction.REPLACE && !draft.photoUri.isNullOrBlank()) {
      encodeScaledPhoto(Uri.parse(draft.photoUri))
    } else {
      null
    }

  fun cleanupTempCroppedPhoto(uriString: String?) {
    if (uriString.isNullOrBlank()) return
    runCatching {
      val parsed = Uri.parse(uriString)
      if (!parsed.scheme.equals("file", ignoreCase = true)) return
      val path = parsed.path ?: return
      val target = java.io.File(path).canonicalFile
      val cacheRoot = context.cacheDir.canonicalFile
      if (target.parentFile == cacheRoot && target.name.startsWith("cropped_contact_") && target.name.endsWith(".jpg")) {
        target.delete()
      }
    }
  }

  private fun appendDraftInsertOperations(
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

  private fun encodeScaledPhoto(uri: Uri): ByteArray? = runCatching {
    val bitmap = AppBitmapCompat.decodeSampledBitmap(resolver, uri, maxDimPx = 800) ?: return@runCatching null
    try {
      ByteArrayOutputStream().use { out ->
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) return@use null
        var bytes = out.toByteArray()
        if (bytes.size > 450_000) {
          out.reset()
          if (bitmap.compress(Bitmap.CompressFormat.JPEG, 78, out)) {
            bytes = out.toByteArray()
          }
        }
        bytes
      }
    } finally {
      bitmap.recycle()
    }
  }.getOrNull()

  private fun findFirstDataId(rawContactId: Long, mimetype: String): Long? = runCatching {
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

  private fun findAnyRawContactId(contactId: Long): Long? = runCatching {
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

  private data class RawContactInfo(
    val rawContactId: Long,
    val accountName: String?,
    val accountType: String?,
  )

  private fun pickPrimaryWritableRaw(raws: List<RawContactInfo>): RawContactInfo? {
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

  private fun queryPrimaryAccountsByContact(): Map<Long, ContactAccount> {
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

  private fun findPrimaryWritableRawContact(contactId: Long): RawContactInfo? {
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

  private fun lookupContactIdForRaw(rawContactId: Long): Long? = runCatching {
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

  private fun observeSystemChanges(): Flow<Unit> = callbackFlow {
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

  private fun queryPhonesByContact(): Map<Long, List<String>> {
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

  private fun queryEmailsByContact(): Map<Long, String> {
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

  private fun queryContacts(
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

        if (canReuse && prev != null) {
          reusedIdsOut.add(contactId)
          entities.add(prev)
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
