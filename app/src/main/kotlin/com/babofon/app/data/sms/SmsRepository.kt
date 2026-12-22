package com.babofon.app.data.sms

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import androidx.core.content.ContextCompat
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.babofon.app.core.common.BatchTimestampFormatter
import com.babofon.app.core.common.queryPagedCompat
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.core.telecom.SimManager
import com.babofon.app.data.blocklist.BlockedNumbersSnapshot
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.data.local.SmsThreadMetaDao
import com.babofon.app.data.local.SmsThreadMetaEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

private data class SmsPageKey(
  val beforeDate: Long? = null,
  val beforeId: Long? = null,
  val limitOverride: Int? = null,
)

@Singleton
class SmsRepository @Inject constructor(
  @ApplicationContext private val context: Context,
  private val contactsRepository: ContactsRepository,
  private val blocklistRepository: BlocklistRepository,
  private val smsThreadMetaDao: SmsThreadMetaDao,
  private val normalizer: PhoneNumberNormalizer,
  private val simManager: SimManager,
) {
  private val resolver: ContentResolver = context.contentResolver

  private data class RawThreadSummary(
    val threadId: Long,
    val latestMsgId: Long,
    var address: String,
    val latestDate: Long,
    val subId: Int,
    var unreadCount: Int,
  )

  @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
  fun observeThreads(
    queryFlow: Flow<String>,
    showArchivedFlow: Flow<Boolean>,
  ): Flow<List<SmsThreadItemUi>> {
    contactsRepository.ensureObserverStarted()
    blocklistRepository.ensureKeysObserverStarted()
    val triggers = combine(
      observeSmsChanges().onStart { emit(Unit) }.debounce(200L),
      smsThreadMetaDao.observeAll(),
      contactsRepository.contactCacheRevision,
      blocklistRepository.blockedSnapshotFlow,
    ) { _, metaList, _, blockedSnapshot ->
      metaList.associateBy { it.threadId } to blockedSnapshot
    }
    return combine(
      triggers,
      queryFlow,
      showArchivedFlow,
    ) { (metaByThread, blockedSnapshot), query, showArchived ->
      Triple(metaByThread to blockedSnapshot, query.trim(), showArchived)
    }.mapLatest { (statePair, query, showArchived) ->
      loadThreads(statePair.first, statePair.second, query, showArchived)
    }.flowOn(Dispatchers.IO)
  }

  @OptIn(FlowPreview::class)
  fun observePagedMessages(threadId: Long): Flow<PagingData<SmsMessageUi>> {
    val currentSource = AtomicReference<SmsMessagesPagingSource?>(null)
    val pager = Pager(
      config = PagingConfig(
        pageSize = 40,
        initialLoadSize = 40,
        prefetchDistance = 15,
        enablePlaceholders = false,
      ),
      pagingSourceFactory = {
        SmsMessagesPagingSource(
          context = context,
          resolver = resolver,
          simManager = simManager,
          threadId = threadId,
        ).also { currentSource.set(it) }
      },
    )
    return channelFlow {
      val observerJob = launch {
        observeSmsChanges()
          .debounce(150L)
          .collect { currentSource.get()?.invalidate() }
      }
      try {
        pager.flow.collect { send(it) }
      } finally {
        observerJob.cancel()
      }
    }
  }

  fun observeThreadMeta(threadId: Long): Flow<SmsThreadMetaEntity?> =
    smsThreadMetaDao.observeByThreadId(threadId)

  suspend fun getThreadMeta(threadId: Long): SmsThreadMetaEntity? = withContext(Dispatchers.IO) {
    smsThreadMetaDao.getByThreadId(threadId)
  }

  suspend fun findThreadIdByAddress(address: String): Long? = withContext(Dispatchers.IO) {
    if (!hasReadSmsPermission()) return@withContext null
    val clean = address.trim()
    if (clean.isEmpty()) return@withContext null

    val direct = runCatching {
      resolver.queryPagedCompat(
        uri = Telephony.Sms.CONTENT_URI,
        projection = arrayOf(Telephony.Sms.THREAD_ID),
        selection = "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.THREAD_ID} > 0",
        selectionArgs = arrayOf(clean),
        sortOrder = "${Telephony.Sms.DATE} DESC",
        limit = 1,
      )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getLong(0).takeIf { it > 0L } else null
      }
    }.getOrNull()
    if (direct != null) return@withContext direct

    val targetKey = normalizer.comparisonKey(clean)
    val targetE164 = normalizer.normalizeToE164(clean)
    if (targetKey.isEmpty()) return@withContext null

    val seenThreads = HashSet<Long>()
    val digitsOnly = clean.filter { it.isDigit() }
    val likePattern = if (digitsOnly.length >= 4) {
      "%" + digitsOnly.takeLast(4).toCharArray().joinToString("%") + "%"
    } else if (digitsOnly.length >= 2) {
      "%" + digitsOnly.toCharArray().joinToString("%") + "%"
    } else {
      null
    }
    val selection = if (likePattern != null) {
      "${Telephony.Sms.THREAD_ID} > 0 AND ${Telephony.Sms.ADDRESS} LIKE ?"
    } else {
      "${Telephony.Sms.THREAD_ID} > 0"
    }
    val selectionArgs = if (likePattern != null) {
      arrayOf(likePattern)
    } else {
      null
    }
    runCatching {
      resolver.queryPagedCompat(
        uri = Telephony.Sms.CONTENT_URI,
        projection = arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS),
        selection = selection,
        selectionArgs = selectionArgs,
        sortOrder = "${Telephony.Sms.DATE} DESC",
        limit = 500,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val tid = cursor.getLong(0)
          if (!seenThreads.add(tid)) continue
          val rowAddr = cursor.getString(1)?.trim().orEmpty()
          if (rowAddr.isEmpty()) continue
          if (normalizer.comparisonKey(rowAddr) == targetKey) {
            val rowE164 = normalizer.normalizeToE164(rowAddr)
            if (!(targetE164.startsWith("+") && rowE164.startsWith("+") && targetE164 != rowE164)) {
              return@use tid
            }
          }
        }
        null
      }
    }.getOrNull()
  }

  suspend fun getOrCreateThreadId(address: String): Long = withContext(Dispatchers.IO) {
    runCatching {
      Telephony.Threads.getOrCreateThreadId(context, address.trim())
    }.getOrElse { -1L }
  }

  suspend fun findThreadAddress(threadId: Long): String? = withContext(Dispatchers.IO) {
    if (!hasReadSmsPermission()) return@withContext null
    runCatching {
      resolver.queryPagedCompat(
        uri = Telephony.Sms.CONTENT_URI,
        projection = arrayOf(Telephony.Sms.ADDRESS),
        selection = "${Telephony.Sms.THREAD_ID} = ?",
        selectionArgs = arrayOf(threadId.toString()),
        sortOrder = "${Telephony.Sms.DATE} DESC",
        limit = 1,
      )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
      }
    }.getOrNull()
  }

  suspend fun markThreadRead(threadId: Long) = markThreadsRead(setOf(threadId))

  suspend fun markThreadsRead(threadIds: Set<Long>) = withContext(Dispatchers.IO) {
    if (threadIds.isEmpty()) return@withContext
    val values = ContentValues().apply {
      put(Telephony.Sms.READ, 1)
      put(Telephony.Sms.SEEN, 1)
    }
    threadIds.toList().chunked(200).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      runCatching {
        resolver.update(
          Telephony.Sms.CONTENT_URI,
          values,
          "${Telephony.Sms.THREAD_ID} IN ($placeholders) AND (${Telephony.Sms.READ} = 0 OR ${Telephony.Sms.SEEN} = 0)",
          args,
        )
      }
    }
  }

  suspend fun setPinned(threadId: Long, pinned: Boolean) = withContext(Dispatchers.IO) {
    smsThreadMetaDao.setPinned(threadId, pinned)
  }

  suspend fun setArchived(threadId: Long, archived: Boolean) = withContext(Dispatchers.IO) {
    smsThreadMetaDao.setArchived(threadId, archived)
  }

  suspend fun setPreferredSimSlot(threadId: Long, simSlot: Int?) = withContext(Dispatchers.IO) {
    smsThreadMetaDao.setPreferredSimSlot(threadId, simSlot)
  }

  suspend fun setDraftText(threadId: Long, draftText: String) = withContext(Dispatchers.IO) {
    smsThreadMetaDao.setDraftText(threadId, draftText)
  }

  suspend fun deleteThread(threadId: Long): Boolean = deleteThreads(setOf(threadId))

  suspend fun setThreadsPinned(threadIds: Set<Long>, pinned: Boolean) = withContext(Dispatchers.IO) {
    threadIds.forEach { smsThreadMetaDao.setPinned(it, pinned) }
  }

  suspend fun deleteThreads(threadIds: Set<Long>): Boolean = withContext(Dispatchers.IO) {
    if (threadIds.isEmpty()) return@withContext false
    var deletedTotal = 0
    threadIds.toList().chunked(200).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      val deleted = runCatching {
        resolver.delete(
          Telephony.Sms.CONTENT_URI,
          "${Telephony.Sms.THREAD_ID} IN ($placeholders)",
          args,
        )
      }.getOrDefault(0)
      if (deleted > 0) {
        deletedTotal += deleted
        smsThreadMetaDao.deleteByThreadIds(chunk)
      }
    }
    deletedTotal > 0
  }

  suspend fun deleteMessage(messageId: Long): Boolean = withContext(Dispatchers.IO) {
    runCatching {
      val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
      resolver.delete(uri, null, null) > 0
    }.getOrDefault(false)
  }

  private fun hasReadSmsPermission(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

  private suspend fun loadThreads(
    metaByThread: Map<Long, SmsThreadMetaEntity>,
    blockedSnapshot: BlockedNumbersSnapshot,
    query: String,
    showArchived: Boolean,
  ): List<SmsThreadItemUi> {
    if (!hasReadSmsPermission()) return emptyList()
    val unreadByThread = HashMap<Long, Int>()
    runCatching {
      resolver.query(
        Telephony.Sms.Inbox.CONTENT_URI,
        arrayOf(Telephony.Sms.THREAD_ID),
        "${Telephony.Sms.THREAD_ID} > 0 AND ${Telephony.Sms.READ} = 0",
        null,
        null,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val tid = cursor.getLong(0)
          unreadByThread[tid] = (unreadByThread[tid] ?: 0) + 1
        }
      }
    }

    val summaries = LinkedHashMap<Long, RawThreadSummary>()
    runCatching {
      resolver.query(
        Telephony.Sms.CONTENT_URI,
        arrayOf(
          Telephony.Sms._ID,
          Telephony.Sms.THREAD_ID,
          Telephony.Sms.ADDRESS,
          Telephony.Sms.DATE,
          Telephony.Sms.SUBSCRIPTION_ID,
        ),
        "${Telephony.Sms.THREAD_ID} > 0",
        null,
        "${Telephony.Sms.DATE} DESC, ${Telephony.Sms._ID} DESC",
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val threadId = cursor.getLong(1)
          val existing = summaries[threadId]
          if (existing == null) {
            val msgId = cursor.getLong(0)
            val address = cursor.getString(2).orEmpty()
            val date = cursor.getLong(3)
            val subId = if (cursor.isNull(4)) -1 else cursor.getInt(4)
            summaries[threadId] = RawThreadSummary(
              threadId = threadId,
              latestMsgId = msgId,
              address = address,
              latestDate = date,
              subId = subId,
              unreadCount = unreadByThread[threadId] ?: 0,
            )
          } else if (existing.address.isBlank()) {
            val address = cursor.getString(2).orEmpty()
            if (address.isNotBlank()) {
              existing.address = address
            }
          }
        }
      }
    }

    val region = normalizer.defaultRegion()
    val analyzedByThread = HashMap<Long, com.babofon.app.core.phone.AnalyzedPhone>(summaries.size)
    val visibleSummaries = summaries.values.filter { raw ->
      val meta = metaByThread[raw.threadId]
      val isArchived = meta?.isArchived == true
      if (isArchived != showArchived) return@filter false
      val analyzed = normalizer.analyze(raw.address, region)
      analyzedByThread[raw.threadId] = analyzed
      !blocklistRepository.isPrecomputedBlocked(blockedSnapshot, analyzed.comparisonKey, analyzed.e164)
    }
    if (visibleSummaries.isEmpty()) return emptyList()

    val bodyByMsgId = HashMap<Long, String>(visibleSummaries.size)
    visibleSummaries.map { it.latestMsgId }.chunked(300).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      runCatching {
        resolver.query(
          Telephony.Sms.CONTENT_URI,
          arrayOf(Telephony.Sms._ID, Telephony.Sms.BODY),
          "${Telephony.Sms._ID} IN ($placeholders)",
          args,
          null,
        )?.use { cursor ->
          while (cursor.moveToNext()) {
            bodyByMsgId[cursor.getLong(0)] = cursor.getString(1).orEmpty()
          }
        }
      }
    }

    val dialableAddresses = visibleSummaries
      .filter { !SmsSenderClassifier.isReadOnlySender(it.address) && it.address.isNotBlank() }
      .map { it.address }
    val contactsByRaw = contactsRepository.findContactsForRawNumbers(dialableAddresses)
    val formatter = BatchTimestampFormatter(System.currentTimeMillis())
    val simSlotCache = HashMap<Int, Int?>()

    return visibleSummaries.mapNotNull { raw ->
      val meta = metaByThread[raw.threadId]
      val isArchived = meta?.isArchived == true
      val isReadOnly = SmsSenderClassifier.isReadOnlySender(raw.address)
      val analyzed = analyzedByThread[raw.threadId] ?: normalizer.analyze(raw.address, region)
      val contact = if (!isReadOnly && raw.address.isNotBlank()) contactsByRaw[raw.address] else null
      val displayName = contact?.displayName
        ?: if (isReadOnly) raw.address else analyzed.formatted.ifBlank { raw.address }
      val snippet = bodyByMsgId[raw.latestMsgId].orEmpty()

      if (query.isNotEmpty()) {
        val matches = displayName.contains(query, ignoreCase = true) ||
          raw.address.contains(query, ignoreCase = true) ||
          snippet.contains(query, ignoreCase = true)
        if (!matches) return@mapNotNull null
      }

      val simSlot = if (raw.subId >= 0) {
        simSlotCache.getOrPut(raw.subId) { simManager.resolveSimSlot(raw.subId.toString()) }
      } else {
        null
      }

      SmsThreadItemUi(
        threadId = raw.threadId,
        address = raw.address,
        comparisonKey = analyzed.comparisonKey,
        e164Address = if (isReadOnly) "" else analyzed.e164,
        displayName = displayName,
        photoUri = contact?.photoUri,
        contactId = contact?.contactId,
        snippet = snippet,
        timestampMillis = raw.latestDate,
        timestampLabel = formatter.format(raw.latestDate),
        unreadCount = raw.unreadCount,
        simSlot = simSlot,
        isPinned = meta?.isPinned == true,
        isArchived = isArchived,
        isReadOnly = isReadOnly,
      )
    }.sortedWith(
      compareByDescending<SmsThreadItemUi> { it.isPinned }
        .thenByDescending { it.timestampMillis },
    )
  }

  fun observeSmsChanges(): Flow<Unit> = callbackFlow {
    if (!hasReadSmsPermission()) {
      awaitClose {}
      return@callbackFlow
    }
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
      override fun onChange(selfChange: Boolean) {
        trySend(Unit)
      }
    }
    val registered = runCatching {
      resolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
    }.isSuccess
    awaitClose {
      if (registered) {
        runCatching { resolver.unregisterContentObserver(observer) }
      }
    }
  }
}

private class SmsMessagesPagingSource(
  private val context: Context,
  private val resolver: ContentResolver,
  private val simManager: SimManager,
  private val threadId: Long,
) : PagingSource<SmsPageKey, SmsMessageUi>() {

  private fun hasReadSmsPermission(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

  override suspend fun load(params: LoadParams<SmsPageKey>): LoadResult<SmsPageKey, SmsMessageUi> =
    withContext(Dispatchers.IO) {
      if (!hasReadSmsPermission() || threadId <= 0L) {
        return@withContext LoadResult.Page(data = emptyList(), prevKey = null, nextKey = null)
      }
      val key = params.key
      val limit = key?.limitOverride ?: params.loadSize
      val beforeDate = key?.beforeDate
      val beforeId = key?.beforeId

      val selection: String
      val selectionArgs: Array<String>
      if (beforeDate != null && beforeId != null) {
        selection = "${Telephony.Sms.THREAD_ID} = ? AND (${Telephony.Sms.DATE} < ? OR (${Telephony.Sms.DATE} = ? AND ${Telephony.Sms._ID} < ?))"
        selectionArgs = arrayOf(
          threadId.toString(),
          beforeDate.toString(),
          beforeDate.toString(),
          beforeId.toString(),
        )
      } else {
        selection = "${Telephony.Sms.THREAD_ID} = ?"
        selectionArgs = arrayOf(threadId.toString())
      }

      val result = mutableListOf<SmsMessageUi>()
      val formatter = BatchTimestampFormatter(System.currentTimeMillis())
      val simSlotCache = HashMap<Int, Int?>()
      try {
        resolver.queryPagedCompat(
          uri = Telephony.Sms.CONTENT_URI,
          projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.STATUS,
            Telephony.Sms.SUBSCRIPTION_ID,
          ),
          selection = selection,
          selectionArgs = selectionArgs,
          sortOrder = "${Telephony.Sms.DATE} DESC, ${Telephony.Sms._ID} DESC",
          limit = limit,
        )?.use { cursor ->
          while (cursor.moveToNext() && result.size < limit) {
            val id = cursor.getLong(0)
            val address = cursor.getString(1).orEmpty()
            val body = cursor.getString(2).orEmpty()
            val date = cursor.getLong(3)
            val type = cursor.getInt(4)
            val status = cursor.getInt(5)
            val subId = if (cursor.isNull(6)) -1 else cursor.getInt(6)

            val deliveryStatus = SmsStatusMapper.mapDeliveryStatus(type, status)
            val simSlot = if (subId >= 0) {
              simSlotCache.getOrPut(subId) { simManager.resolveSimSlot(subId.toString()) }
            } else {
              null
            }
            result.add(
              SmsMessageUi(
                id = id,
                threadId = threadId,
                address = address,
                body = body,
                timestampMillis = date,
                timestampLabel = formatter.format(date),
                isIncoming = type == Telephony.Sms.MESSAGE_TYPE_INBOX,
                status = deliveryStatus,
                simSlot = simSlot,
              ),
            )
          }
        }
        val last = result.lastOrNull()
        val nextKey = if (result.size < limit || last == null) {
          null
        } else {
          SmsPageKey(beforeDate = last.timestampMillis, beforeId = last.id)
        }
        LoadResult.Page(data = result, prevKey = null, nextKey = nextKey)
      } catch (e: Exception) {
        LoadResult.Error(e)
      }
    }

  override fun getRefreshKey(state: PagingState<SmsPageKey, SmsMessageUi>): SmsPageKey? {
    val anchor = state.anchorPosition ?: return null
    val needed = (anchor + state.config.pageSize).coerceAtLeast(state.config.initialLoadSize)
    return SmsPageKey(limitOverride = needed)
  }
}
