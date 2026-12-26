package com.babofon.app.data.contacts

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import androidx.core.content.ContextCompat
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room.withTransaction
import com.babofon.app.core.common.escapeSqlLike
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.designsystem.ContactPhotoLoader
import com.babofon.app.core.di.ApplicationScope
import com.babofon.app.core.di.IoDispatcher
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
  private val photoStorage: ContactPhotoStorage,
  private val contentHelper: ContactsContentHelper,
  private val appPreferences: AppPreferences,
  @ApplicationScope private val syncScope: CoroutineScope,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
  private val resolver: ContentResolver = context.contentResolver
  private val syncMetaPrefs by lazy { context.getSharedPreferences("contacts_sync_meta", Context.MODE_PRIVATE) }
  private val syncMutex = Mutex()

  @Volatile
  private var observerStarted = false
  @Volatile
  private var syncedAccountFilterKey: String? = null
  @Volatile
  private var activeAccountFilter: ContactAccountFilter = ContactAccountFilter.None

  private val _contactCacheRevision = MutableStateFlow(0L)
  val contactCacheRevision: StateFlow<Long> = _contactCacheRevision.asStateFlow()

  init {
    syncScope.launch(ioDispatcher) {
      syncedAccountFilterKey = syncMetaPrefs.getString("account_filter_key", null)
      appPreferences.settingsFlow
        .map { it.contactAccountFilter }
        .distinctUntilChanged()
        .collect { filter ->
          activeAccountFilter = filter
        }
    }
  }

  suspend fun isAccountFilterActive(): Boolean = currentAccountFilter().isFiltered

  private suspend fun currentAccountFilter(): ContactAccountFilter {
    val filter = runCatching { appPreferences.settingsFlow.first().contactAccountFilter }
      .getOrDefault(activeAccountFilter)
    activeAccountFilter = filter
    return filter
  }

  private fun isRoomCacheFreshFor(filter: ContactAccountFilter): Boolean =
    hasReadContacts() && !filter.isNone && syncedAccountFilterKey == filter.canonicalFingerprint()

  suspend fun ensureAccountIncludedInFilter(account: ContactAccount) {
    val current = currentAccountFilter()
    val updated = current.includingAccount(account.accountName, account.accountType)
    if (updated != current) {
      appPreferences.setContactAccountFilter(updated)
      activeAccountFilter = updated
    }
  }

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
      syncScope.launch(ioDispatcher) {
        syncFromSystem()
        syncBlockedContacts(blocklistRepository.blockedSnapshotFlow.value)
        contentHelper.observeSystemChanges(::hasReadContacts)
          .debounce(400L)
          .collect { syncFromSystem() }
      }
      syncScope.launch(ioDispatcher) {
        appPreferences.settingsFlow
          .map { it.contactAccountFilter }
          .distinctUntilChanged()
          .drop(1)
          .collect { filter ->
            activeAccountFilter = filter
            syncFromSystem()
          }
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

  private suspend fun syncBlockedContacts(snapshot: BlockedNumbersSnapshot) = withContext(ioDispatcher) {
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

  suspend fun getAllVisibleContactIds(query: String): List<Long> = withContext(ioDispatcher) {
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

  suspend fun getPhoneNumbersForContacts(contactIds: Set<Long>): List<String> = withContext(ioDispatcher) {
    if (contactIds.isEmpty() || !hasReadContacts()) return@withContext emptyList()
    val filter = currentAccountFilter()
    if (filter.isNone) return@withContext emptyList()
    val allowedRawIds = if (filter.isFiltered) {
      contentHelper.resolveAllowedRawContacts(filter)?.allowedRawContactIds ?: emptySet()
    } else {
      null
    }
    contentHelper.queryPhoneNumbersForContacts(contactIds, allowedRawIds)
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

  suspend fun searchDialpadContacts(digits: String): List<ContactRowUi> = withContext(ioDispatcher) {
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

  suspend fun findContactByPhone(rawNumber: String): ContactPhoneEntity? = withContext(ioDispatcher) {
    ensureObserverStarted()
    val filter = currentAccountFilter()
    if (!isRoomCacheFreshFor(filter)) return@withContext null
    val region = normalizer.defaultRegion()
    val key = normalizer.comparisonKey(rawNumber, region)
    if (key.isEmpty()) return@withContext null
    val queryE164 = normalizer.normalizeToE164(rawNumber, region)
    val candidates = contactPhoneDao.findByComparisonKeys(listOf(key))
    pickBestPhoneMatch(candidates, queryE164)
  }

  /** Resolves a caller from Room cache first (when fresh for current account filter), falling back to live PhoneLookup. */
  suspend fun findContactByPhoneWithFallback(rawNumber: String): ContactPhoneEntity? =
    withContext(ioDispatcher) {
      val clean = rawNumber.trim()
      if (clean.isEmpty() || !hasReadContacts()) return@withContext null
      val filter = currentAccountFilter()
      if (filter.isNone) return@withContext null
      if (isRoomCacheFreshFor(filter)) {
        findContactByPhone(clean)?.let { return@withContext it }
      }
      lookupSystemContactByPhone(clean, filter)
    }

  /**
   * Checks whether an incoming caller matches any saved contact (Room cache + live PhoneLookup fallback).
   * Returns `true` when READ_CONTACTS is missing so silent-unknown filtering fails safe.
   */
  suspend fun checkIncomingCallerKnown(rawNumber: String): Pair<Boolean, ContactPhoneEntity?> =
    withContext(ioDispatcher) {
      if (!hasReadContacts()) return@withContext true to null
      val clean = rawNumber.trim()
      if (clean.isEmpty()) return@withContext false to null
      val filter = currentAccountFilter()
      if (filter.isNone) return@withContext false to null

      if (isRoomCacheFreshFor(filter)) {
        val cached = findContactByPhone(clean)
        if (cached != null) return@withContext true to cached
      }

      val liveMatch = lookupSystemContactByPhone(clean, filter)
      if (liveMatch != null) return@withContext true to liveMatch
      false to null
    }

  private fun lookupSystemContactByPhone(
    rawNumber: String,
    filter: ContactAccountFilter = activeAccountFilter,
  ): ContactPhoneEntity? {
    if (filter.isNone) return null
    return runCatching {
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
        val region = normalizer.defaultRegion()
        val analyzed = normalizer.analyze(rawNumber, region)
        while (cursor.moveToNext()) {
          val contactId = cursor.getLong(0)
          var name = cursor.getString(1)?.trim().orEmpty()
          var photo = cursor.getString(2)?.takeIf { it.isNotBlank() }
            ?: cursor.getString(3)?.takeIf { it.isNotBlank() }

          if (filter.isFiltered) {
            val matchInfo = contentHelper.inspectContactAccountMatch(contactId, filter)
            if (!matchInfo.isAllowed) continue
            if (matchInfo.isMixed) {
              // Ensure the dialed/incoming number actually belongs to an allowed raw contact, not an excluded one.
              val allowedNumbers = contentHelper.queryPhoneNumbersForRawContacts(contactId, matchInfo.allowedRawIds)
              val numberBelongsToAllowedRaw = analyzed.comparisonKey.isNotEmpty() && allowedNumbers.any { candidateRaw ->
                val candidateAnalyzed = normalizer.analyze(candidateRaw, region)
                candidateAnalyzed.comparisonKey == analyzed.comparisonKey &&
                  !normalizer.hasConflictingE164(analyzed.e164, candidateAnalyzed.e164)
              }
              if (!numberBelongsToAllowedRaw) continue

              val mixed = contentHelper.queryMixedAccountOverrides(
                mixedContactIds = setOf(contactId),
                allowedRawContactIds = matchInfo.allowedRawIds,
              )[contactId]
              name = mixed?.displayName?.trim().orEmpty()
              photo = mixed?.displayPhotoUri ?: if (mixed?.hasAnyPhoto == true) photo else null
            }
          }

          return@use ContactPhoneEntity(
            contactId = contactId,
            rawNumber = rawNumber,
            e164 = analyzed.e164,
            comparisonKey = analyzed.comparisonKey,
            displayName = name.ifBlank { analyzed.formatted.ifBlank { rawNumber } },
            photoUri = photo,
          )
        }
        null
      }
    }.getOrNull()
  }

  suspend fun findContactsForRawNumbers(rawNumbers: List<String>): Map<String, ContactPhoneEntity> =
    withContext(ioDispatcher) {
      ensureObserverStarted()
      if (rawNumbers.isEmpty() || !hasReadContacts()) return@withContext emptyMap()
      val filter = currentAccountFilter()
      if (filter.isNone) return@withContext emptyMap()
      if (!isRoomCacheFreshFor(filter)) {
        syncFromSystem()
        if (!isRoomCacheFreshFor(filter)) return@withContext emptyMap()
      }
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

  suspend fun getContactHighResPhotoUri(contactId: Long): String? = withContext(ioDispatcher) {
    if (!hasReadContacts() || contactId <= 0L) return@withContext null
    val filter = currentAccountFilter()
    if (filter.isNone) return@withContext null
    if (filter.isFiltered) {
      val matchInfo = contentHelper.inspectContactAccountMatch(contactId, filter)
      if (!matchInfo.isAllowed) return@withContext null
      if (matchInfo.isMixed) {
        val mixed = contentHelper.queryMixedAccountOverrides(
          mixedContactIds = setOf(contactId),
          allowedRawContactIds = matchInfo.allowedRawIds,
        )[contactId]
        if (mixed != null) {
          return@withContext mixed.displayPhotoUri ?: if (mixed.hasAnyPhoto) {
            photoStorage.getContactHighResPhotoUri(contactId, true)
          } else {
            null
          }
        }
      }
    }
    photoStorage.getContactHighResPhotoUri(contactId, true)
  }

  suspend fun findNumbersMatchingDigits(digits: String): List<String> = withContext(ioDispatcher) {
    ensureObserverStarted()
    val cleanDigits = digits.filter { it.isDigit() }
    if (cleanDigits.isEmpty()) return@withContext emptyList()
    val ids = contactCacheDao.searchDialpadT9("%${escapeSqlLike(cleanDigits)}%").map { it.contactId }
    if (ids.isEmpty()) return@withContext emptyList()
    contactPhoneDao.getRawNumbersForContacts(ids)
  }

  suspend fun findNumbersMatchingName(query: String): List<String> = withContext(ioDispatcher) {
    ensureObserverStarted()
    val trimmed = query.trim().lowercase(Locale.getDefault())
    if (trimmed.isEmpty()) return@withContext emptyList()
    val ids = contactCacheDao.findContactIdsByName("%${escapeSqlLike(trimmed)}%")
    if (ids.isEmpty()) return@withContext emptyList()
    contactPhoneDao.getRawNumbersForContacts(ids)
  }

  suspend fun syncFromSystem() = withContext(ioDispatcher) {
    syncMutex.withLock {
      if (!hasReadContacts()) {
        runCatching {
          val existingIds = contactCacheDao.getAllContacts().map { it.contactId }
          if (existingIds.isNotEmpty()) {
            database.withTransaction {
              existingIds.chunked(500).forEach { contactCacheDao.deleteByIds(it) }
              contactPhoneDao.clearAll()
            }
            ContactPhotoLoader.clear()
            _contactCacheRevision.update { it + 1L }
          }
          syncedAccountFilterKey = null
        }
        return@withLock
      }
      runCatching {
        val region = normalizer.defaultRegion()
        val filter = currentAccountFilter()
        val accountFilterFingerprint = filter.canonicalFingerprint()
        val regionLocaleKey = "$region|${Locale.getDefault().toLanguageTag()}"
        val lastLocaleKey = syncMetaPrefs.getString("locale_region_key", null)
        val lastAccountFilterKey = syncMetaPrefs.getString("account_filter_key", null)
        val regionOrLocaleChanged = lastLocaleKey != regionLocaleKey
        val accountFilterChanged = lastAccountFilterKey != accountFilterFingerprint

        val existingContacts = contactCacheDao.getAllContacts()
        val existingById = existingContacts.associateBy { it.contactId }
        val existingPhoneCounts = contactPhoneDao.getPhoneCountsByContact()
          .associate { it.contactId to it.phoneCount }
        val phonesTableEmpty = existingPhoneCounts.isEmpty()

        val rawFilter = contentHelper.resolveAllowedRawContacts(filter)
        val mixedOverrides = if (rawFilter != null && rawFilter.mixedContactIds.isNotEmpty()) {
          contentHelper.queryMixedAccountOverrides(rawFilter.mixedContactIds, rawFilter.allowedRawContactIds)
        } else {
          emptyMap()
        }
        val phonesByContact = if (filter.isNone) {
          emptyMap()
        } else {
          contentHelper.queryPhonesByContact(rawFilter?.allowedRawContactIds)
        }
        val emailsByContact = if (filter.isNone) {
          emptyMap()
        } else {
          contentHelper.queryEmailsByContact(rawFilter?.allowedRawContactIds)
        }
        val reusedIds = HashSet<Long>(existingById.size)
        val allowSkip = !regionOrLocaleChanged && !accountFilterChanged && !phonesTableEmpty
        val entities = if (filter.isNone) {
          emptyList()
        } else {
          contentHelper.queryContacts(
            phonesByContact = phonesByContact,
            emailsByContact = emailsByContact,
            region = region,
            existingById = existingById,
            existingPhoneCounts = existingPhoneCounts,
            allowSkip = allowSkip,
            reusedIdsOut = reusedIds,
            allowedContactIds = rawFilter?.allowedContactIds,
            mixedOverrides = mixedOverrides,
          )
        }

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

          val needFullPhoneSeed = (phoneEntitiesByContact.isNotEmpty() && phonesTableEmpty) || accountFilterChanged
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
          contactPhoneDao.deleteOrphaned()
        }
        syncedAccountFilterKey = accountFilterFingerprint
        if (regionOrLocaleChanged || accountFilterChanged) {
          syncMetaPrefs.edit()
            .putString("locale_region_key", regionLocaleKey)
            .putString("account_filter_key", accountFilterFingerprint)
            .apply()
        }
        if (accountFilterChanged || invalidatedPhotoUris.size > 30) {
          ContactPhotoLoader.clear()
        } else {
          invalidatedPhotoUris.forEach { ContactPhotoLoader.invalidate(it) }
        }
        if (didMutate || accountFilterChanged) {
          _contactCacheRevision.update { it + 1L }
        }
      }
    }
  }

  suspend fun getContactDetails(contactId: Long, forEdit: Boolean = false): ContactDetail? =
    withContext(ioDispatcher) {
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

      val filter = currentAccountFilter()
      if (filter.isNone) return@withContext null
      val matchInfo = if (filter.isFiltered) {
        contentHelper.inspectContactAccountMatch(contactId, filter)
      } else {
        null
      }
      if (matchInfo != null && !matchInfo.isAllowed) return@withContext null
      if (matchInfo != null && matchInfo.isMixed) {
        val mixed = contentHelper.queryMixedAccountOverrides(
          mixedContactIds = setOf(contactId),
          allowedRawContactIds = matchInfo.allowedRawIds,
        )[contactId]
        displayName = mixed?.displayName?.trim().orEmpty()
        photoUri = mixed?.displayPhotoUri ?: if (mixed?.hasAnyPhoto == true) photoUri else null
      }

      val primaryRaw = contentHelper.findPrimaryWritableRawContact(contactId, filter)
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

      val (dataSelection, dataSelectionArgs) = when {
        forEdit && primaryRaw != null ->
          "${ContactsContract.Data.RAW_CONTACT_ID} = ?" to arrayOf(primaryRaw.rawContactId.toString())
        matchInfo != null && matchInfo.isMixed && matchInfo.allowedRawIds.isNotEmpty() -> {
          val allowedList = matchInfo.allowedRawIds.toList()
          val placeholders = allowedList.joinToString(",") { "?" }
          "${ContactsContract.Data.RAW_CONTACT_ID} IN ($placeholders)" to allowedList.map { it.toString() }.toTypedArray()
        }
        else ->
          "${ContactsContract.Data.CONTACT_ID} = ?" to arrayOf(contactId.toString())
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

  suspend fun getAllContactDetails(): List<ContactDetail> = withContext(ioDispatcher) {
    if (!hasReadContacts()) return@withContext emptyList()
    val region = normalizer.defaultRegion()
    val accountsByContact = contentHelper.queryPrimaryAccountsByContact()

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

  suspend fun toggleFavorite(contactId: Long, favorite: Boolean): Boolean = withContext(ioDispatcher) {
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

  suspend fun deleteContact(contactId: Long, lookupKey: String): Boolean = withContext(ioDispatcher) {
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

  suspend fun setContactsFavorite(contactIds: Set<Long>, favorite: Boolean): Boolean = withContext(ioDispatcher) {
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

  suspend fun deleteContacts(contactIds: Set<Long>): Int = withContext(ioDispatcher) {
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

  suspend fun createContact(draft: ContactDraft, syncAfter: Boolean = true): Long? = withContext(ioDispatcher) {
    if (!hasWriteContacts()) return@withContext null
    val photoBytes = photoStorage.resolveReplacementPhotoBytes(draft)
    val ops = ArrayList<ContentProviderOperation>()
    val rawContactIndex = 0
    ops.add(
      ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
        .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, draft.account.accountName)
        .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, draft.account.accountType)
        .build(),
    )

    contentHelper.appendDraftInsertOperations(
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
    val contactId = rawId?.let { contentHelper.lookupContactIdForRaw(it) }
    if (contactId != null) {
      ensureAccountIncludedInFilter(draft.account)
    }
    if (syncAfter) {
      syncFromSystem()
    }
    contactId
  }

  suspend fun updateContact(contactId: Long, draft: ContactDraft): Boolean = withContext(ioDispatcher) {
    if (!hasWriteContacts()) return@withContext false
    val filter = currentAccountFilter()
    val replacementPhotoBytes = photoStorage.resolveReplacementPhotoBytes(draft)
    val writableRaw = contentHelper.findPrimaryWritableRawContact(contactId, filter)
    if (writableRaw == null) {
      val existingRawId = contentHelper.findAnyRawContactId(contactId)
      val ops = ArrayList<ContentProviderOperation>()
      ops.add(
        ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
          .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, draft.account.accountName)
          .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, draft.account.accountType)
          .build(),
      )
      contentHelper.appendDraftInsertOperations(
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
      if (newRawId != null) {
        ensureAccountIncludedInFilter(draft.account)
      }
      ContactPhotoLoader.clear()
      syncFromSystem()
      newRawId != null
    } else {
      val ops = ArrayList<ContentProviderOperation>()
      val rawIdStr = writableRaw.rawContactId.toString()

      val nameDataId = draft.structuredNameDataId ?: contentHelper.findFirstDataId(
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

      contentHelper.appendDraftInsertOperations(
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

  suspend fun getWritableAccounts(): List<ContactAccount> = withContext(ioDispatcher) {
    contentHelper.getWritableAccounts(hasReadContacts())
  }

  suspend fun getContactAccountOptions(): List<ContactAccountOption> = withContext(ioDispatcher) {
    contentHelper.getContactAccountOptions(hasReadContacts())
  }

  fun cleanupTempCroppedPhoto(uriString: String?) =
    photoStorage.cleanupTempCroppedPhoto(uriString)
}
