package com.babofon.app.data.calllog

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import androidx.core.content.ContextCompat
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.common.BatchTimestampFormatter
import com.babofon.app.core.common.escapeSqlLike
import com.babofon.app.core.common.queryPagedCompat
import com.babofon.app.core.model.CallDirection
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.core.telecom.SimManager
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.data.local.IgnoredCallHistoryDao
import com.babofon.app.data.local.IgnoredCallHistoryEntity
import com.babofon.app.feature.incall.IgnoredCallTracker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

private data class CallLogPageKey(
  val offset: Int,
  val limit: Int,
  val maxRowsToScan: Int? = null,
)

@Singleton
class CallLogRepository @Inject constructor(
  @ApplicationContext private val context: Context,
  private val contactsRepository: ContactsRepository,
  private val blocklistRepository: BlocklistRepository,
  private val normalizer: PhoneNumberNormalizer,
  private val simManager: SimManager,
  private val ignoredCallHistoryDao: IgnoredCallHistoryDao,
  private val ignoredCallTracker: IgnoredCallTracker,
) {
  private val resolver: ContentResolver = context.contentResolver

  private fun hasReadCallLog(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

  private fun hasWriteCallLog(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALL_LOG) == PackageManager.PERMISSION_GRANTED

  @OptIn(FlowPreview::class)
  fun observePagedCalls(filter: CallLogFilter, query: String): Flow<PagingData<CallLogItemUi>> {
    contactsRepository.ensureObserverStarted()
    blocklistRepository.ensureKeysObserverStarted()
    val trimmedQuery = query.trim()
    val currentSource = AtomicReference<CallLogPagingSource?>(null)
    val pager = Pager(
      config = PagingConfig(
        pageSize = 30,
        initialLoadSize = 30,
        prefetchDistance = 15,
        enablePlaceholders = false,
      ),
      pagingSourceFactory = {
        CallLogPagingSource(
          context = context,
          resolver = resolver,
          contactsRepository = contactsRepository,
          blocklistRepository = blocklistRepository,
          normalizer = normalizer,
          simManager = simManager,
          ignoredCallHistoryDao = ignoredCallHistoryDao,
          ignoredCallTracker = ignoredCallTracker,
          filter = filter,
          query = trimmedQuery,
        ).also { currentSource.set(it) }
      },
    )
    return channelFlow {
      val observerJob = launch {
        merge(
          observeCallLogChanges(),
          contactsRepository.contactCacheRevision.drop(1).map { Unit },
          blocklistRepository.blockedSnapshotFlow.drop(1).map { Unit },
          ignoredCallHistoryDao.observeAllIds().drop(1).map { Unit },
        )
          .debounce(250L)
          .collect { currentSource.get()?.invalidate() }
      }
      try {
        pager.flow.collect { send(it) }
      } finally {
        observerJob.cancel()
      }
    }
  }

  suspend fun markMissedCallsAsRead() = withContext(Dispatchers.IO) {
    if (!hasWriteCallLog()) return@withContext
    val values = ContentValues().apply {
      put(CallLog.Calls.NEW, 0)
      put(CallLog.Calls.IS_READ, 1)
    }
    runCatching {
      resolver.update(
        CallLog.Calls.CONTENT_URI,
        values,
        "${CallLog.Calls.TYPE} = ? AND (${CallLog.Calls.NEW} = 1 OR ${CallLog.Calls.IS_READ} = 0)",
        arrayOf(CallLog.Calls.MISSED_TYPE.toString()),
      )
    }
  }

  suspend fun loadUnreadMissedCalls(limit: Int = 20): List<UnreadMissedCall> = withContext(Dispatchers.IO) {
    if (!hasReadCallLog()) return@withContext emptyList()
    data class RawMissed(
      val id: Long,
      val number: String,
      val presentation: Int,
      val cachedName: String?,
      val date: Long,
    )
    val rawRows = ArrayList<RawMissed>()
    runCatching {
      resolver.queryPagedCompat(
        uri = CallLog.Calls.CONTENT_URI,
        projection = arrayOf(
          CallLog.Calls._ID,
          CallLog.Calls.NUMBER,
          CallLog.Calls.NUMBER_PRESENTATION,
          CallLog.Calls.CACHED_NAME,
          CallLog.Calls.DATE,
        ),
        selection = "${CallLog.Calls.TYPE} = ? AND (${CallLog.Calls.NEW} = 1 OR ${CallLog.Calls.IS_READ} = 0)",
        selectionArgs = arrayOf(CallLog.Calls.MISSED_TYPE.toString()),
        sortOrder = "${CallLog.Calls.DATE} DESC, ${CallLog.Calls._ID} DESC",
        limit = limit,
      )?.use { cursor ->
        while (cursor.moveToNext() && rawRows.size < limit) {
          rawRows.add(
            RawMissed(
              id = cursor.getLong(0),
              number = cursor.getString(1).orEmpty(),
              presentation = cursor.getInt(2),
              cachedName = cursor.getString(3),
              date = cursor.getLong(4),
            ),
          )
        }
      }
    }
    if (rawRows.isEmpty()) return@withContext emptyList()

    val blockedSnapshot = blocklistRepository.blockedSnapshotFlow.value
    val region = normalizer.defaultRegion()
    val visibleRows = rawRows.filter { rec ->
      val isAllowed = rec.presentation == CallLog.Calls.PRESENTATION_ALLOWED && rec.number.isNotBlank()
      if (!isAllowed) {
        true
      } else {
        val analyzed = normalizer.analyze(rec.number, region)
        !blocklistRepository.isPrecomputedBlocked(blockedSnapshot, analyzed.comparisonKey, analyzed.e164)
      }
    }
    if (visibleRows.isEmpty()) return@withContext emptyList()

    val allowedNumbers = visibleRows
      .filter { it.presentation == CallLog.Calls.PRESENTATION_ALLOWED && it.number.isNotBlank() }
      .map { it.number }
    val contactsByRaw = contactsRepository.findContactsForRawNumbers(allowedNumbers)
    val allowSystemCachedName = !contactsRepository.isAccountFilterActive()
    val resCtx = AppLocaleManager.localizedContext(context)

    visibleRows.map { rec ->
      val isAllowed = rec.presentation == CallLog.Calls.PRESENTATION_ALLOWED && rec.number.isNotBlank()
      val formattedNumber = when (rec.presentation) {
        CallLog.Calls.PRESENTATION_RESTRICTED -> resCtx.getString(R.string.call_private_number)
        CallLog.Calls.PRESENTATION_UNKNOWN -> resCtx.getString(R.string.call_unknown_number)
        CallLog.Calls.PRESENTATION_PAYPHONE -> resCtx.getString(R.string.call_payphone_number)
        else -> normalizer.formatForDisplay(rec.number, region).ifBlank {
          resCtx.getString(R.string.call_unknown_number)
        }
      }
      val displayName = if (isAllowed) {
        contactsByRaw[rec.number]?.displayName
          ?: (if (allowSystemCachedName) rec.cachedName?.takeIf { it.isNotBlank() } else null)
          ?: formattedNumber
      } else {
        formattedNumber
      }
      UnreadMissedCall(
        id = rec.id,
        rawNumber = if (isAllowed) rec.number else "",
        presentation = rec.presentation,
        displayName = displayName,
        timestampMillis = rec.date,
      )
    }
  }

  suspend fun markCallEntriesAsRead(callIds: Collection<Long>): Int = withContext(Dispatchers.IO) {
    if (callIds.isEmpty() || !hasWriteCallLog()) return@withContext 0
    val values = ContentValues().apply {
      put(CallLog.Calls.NEW, 0)
      put(CallLog.Calls.IS_READ, 1)
    }
    var updatedTotal = 0
    callIds.distinct().chunked(200).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      updatedTotal += runCatching {
        resolver.update(
          CallLog.Calls.CONTENT_URI,
          values,
          "${CallLog.Calls._ID} IN ($placeholders)",
          args,
        )
      }.getOrDefault(0)
    }
    updatedTotal
  }

  suspend fun getRecordedIgnoredCallIds(): Set<Long> = withContext(Dispatchers.IO) {
    runCatching { ignoredCallHistoryDao.getAllIds().toHashSet() }.getOrDefault(emptySet())
  }

  suspend fun recordIgnoredCallEntries(callIds: Collection<Long>) = withContext(Dispatchers.IO) {
    if (callIds.isEmpty()) return@withContext
    val now = System.currentTimeMillis()
    val cutoff = now - 180L * 24L * 60L * 60L * 1000L
    runCatching {
      ignoredCallHistoryDao.deleteOlderThan(cutoff)
      callIds.distinct().chunked(200).forEach { chunk ->
        ignoredCallHistoryDao.insertAll(chunk.map { IgnoredCallHistoryEntity(callLogId = it, createdAtMillis = now) })
      }
    }
  }

  suspend fun findRecentMissedCallEntries(sinceMillis: Long, limit: Int = 20): List<UnreadMissedCall> =
    withContext(Dispatchers.IO) {
      if (!hasReadCallLog()) return@withContext emptyList()
      val rows = ArrayList<UnreadMissedCall>()
      runCatching {
        resolver.queryPagedCompat(
          uri = CallLog.Calls.CONTENT_URI,
          projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.NUMBER_PRESENTATION,
            CallLog.Calls.DATE,
          ),
          selection = "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.DATE} >= ?",
          selectionArgs = arrayOf(CallLog.Calls.MISSED_TYPE.toString(), sinceMillis.toString()),
          sortOrder = "${CallLog.Calls.DATE} DESC, ${CallLog.Calls._ID} DESC",
          limit = limit,
        )?.use { cursor ->
          while (cursor.moveToNext() && rows.size < limit) {
            val presentation = cursor.getInt(2)
            val number = cursor.getString(1).orEmpty()
            val isAllowed = presentation == CallLog.Calls.PRESENTATION_ALLOWED && number.isNotBlank()
            rows.add(
              UnreadMissedCall(
                id = cursor.getLong(0),
                rawNumber = if (isAllowed) number else "",
                presentation = presentation,
                displayName = number,
                timestampMillis = cursor.getLong(3),
              ),
            )
          }
        }
      }
      rows
    }

  suspend fun deleteCallEntry(callId: Long): Boolean = deleteCallEntries(setOf(callId))

  suspend fun deleteCallEntries(callIds: Set<Long>): Boolean = withContext(Dispatchers.IO) {
    if (callIds.isEmpty()) return@withContext true
    var deletedTotal = 0
    callIds.toList().chunked(200).forEach { chunk ->
      val placeholders = chunk.joinToString(",") { "?" }
      val args = chunk.map { it.toString() }.toTypedArray()
      val deleted = runCatching {
        resolver.delete(
          CallLog.Calls.CONTENT_URI,
          "${CallLog.Calls._ID} IN ($placeholders)",
          args,
        )
      }.getOrDefault(0)
      deletedTotal += deleted
      if (deleted > 0) {
        runCatching { ignoredCallHistoryDao.deleteByIds(chunk) }
      }
    }
    deletedTotal > 0
  }

  private fun observeCallLogChanges(): Flow<Unit> = callbackFlow {
    if (!hasReadCallLog()) {
      awaitClose {}
      return@callbackFlow
    }
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
      override fun onChange(selfChange: Boolean) {
        trySend(Unit)
      }
    }
    val registered = runCatching {
      resolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, observer)
    }.isSuccess
    awaitClose {
      if (registered) {
        runCatching { resolver.unregisterContentObserver(observer) }
      }
    }
  }
}

private class CallLogPagingSource(
  private val context: Context,
  private val resolver: ContentResolver,
  private val contactsRepository: ContactsRepository,
  private val blocklistRepository: BlocklistRepository,
  private val normalizer: PhoneNumberNormalizer,
  private val simManager: SimManager,
  private val ignoredCallHistoryDao: IgnoredCallHistoryDao,
  private val ignoredCallTracker: IgnoredCallTracker,
  private val filter: CallLogFilter,
  private val query: String,
) : PagingSource<CallLogPageKey, CallLogItemUi>() {

  private data class RawCallRecord(
    val id: Long,
    val number: String,
    val presentation: Int,
    val cachedName: String?,
    val type: Int,
    val date: Long,
    val duration: Long,
    val phoneAccountId: String?,
  )

  private fun hasReadCallLog(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

  override suspend fun load(params: LoadParams<CallLogPageKey>): LoadResult<CallLogPageKey, CallLogItemUi> =
    withContext(Dispatchers.IO) {
      if (!hasReadCallLog()) {
        return@withContext LoadResult.Page(data = emptyList(), prevKey = null, nextKey = null)
      }
      val offset = params.key?.offset ?: 0
      val limit = params.key?.limit ?: params.loadSize
      val maxRowsToScan = params.key?.maxRowsToScan

      try {
        val allowSystemCachedName = !contactsRepository.isAccountFilterActive()
        val contactMatchedNumbers = buildList {
          if (query.any { it.isLetter() }) {
            addAll(contactsRepository.findNumbersMatchingName(query))
          }
          val digitsOnly = query.filter { it.isDigit() }
          if (digitsOnly.length >= 2) {
            addAll(contactsRepository.findNumbersMatchingDigits(digitsOnly))
          }
        }.distinct()
        val (selection, selectionArgs) = buildSelection(
          filter = filter,
          query = query,
          contactMatchedNumbers = contactMatchedNumbers,
          allowSystemCachedName = allowSystemCachedName,
        )
        val projection = arrayOf(
          CallLog.Calls._ID,
          CallLog.Calls.NUMBER,
          CallLog.Calls.NUMBER_PRESENTATION,
          CallLog.Calls.CACHED_NAME,
          CallLog.Calls.TYPE,
          CallLog.Calls.DATE,
          CallLog.Calls.DURATION,
          CallLog.Calls.PHONE_ACCOUNT_ID,
        )

        val blockedSnapshot = blocklistRepository.blockedSnapshotFlow.value
        val ignoredCallIds = runCatching { ignoredCallHistoryDao.getAllIds().toHashSet() }.getOrDefault(emptySet())
        val nowMillis = System.currentTimeMillis()
        val region = normalizer.defaultRegion()
        val formatter = BatchTimestampFormatter(nowMillis)
        val mapped = ArrayList<CallLogItemUi>(limit)
        var cursorOffset = offset
        var scannedTotal = 0
        var exhausted = false
        var guardIterations = 0

        while (mapped.size < limit && !exhausted && guardIterations < 40) {
          if (maxRowsToScan != null && scannedTotal >= maxRowsToScan) break
          val remainingBudget = maxRowsToScan?.let { it - scannedTotal } ?: Int.MAX_VALUE
          val batchLimit = if (maxRowsToScan != null) {
            minOf(maxOf(limit, 40), remainingBudget)
          } else if (mapped.isEmpty() && guardIterations > 0) {
            100
          } else {
            maxOf(limit, 40)
          }
          if (batchLimit <= 0) break
          guardIterations++
          val rawRecords = mutableListOf<RawCallRecord>()
          resolver.queryPagedCompat(
            uri = CallLog.Calls.CONTENT_URI,
            projection = projection,
            selection = selection,
            selectionArgs = selectionArgs,
            sortOrder = "${CallLog.Calls.DATE} DESC, ${CallLog.Calls._ID} DESC",
            limit = batchLimit,
            offset = cursorOffset,
          )?.use { cursor ->
            while (cursor.moveToNext() && rawRecords.size < batchLimit) {
              rawRecords.add(
                RawCallRecord(
                  id = cursor.getLong(0),
                  number = cursor.getString(1).orEmpty(),
                  presentation = cursor.getInt(2),
                  cachedName = cursor.getString(3),
                  type = cursor.getInt(4),
                  date = cursor.getLong(5),
                  duration = cursor.getLong(6),
                  phoneAccountId = cursor.getString(7),
                ),
              )
            }
          }

          cursorOffset += rawRecords.size
          scannedTotal += rawRecords.size
          if (rawRecords.size < batchLimit) {
            exhausted = true
          }
          if (rawRecords.isEmpty()) break

          val nonBlockedAllowed = ArrayList<RawCallRecord>(rawRecords.size)
          val analyzedByNumber = HashMap<String, com.babofon.app.core.phone.AnalyzedPhone>()
          val visibleRecords = rawRecords.filter { rec ->
            val isAllowed = rec.presentation == CallLog.Calls.PRESENTATION_ALLOWED && rec.number.isNotBlank()
            if (!isAllowed) {
              true
            } else {
              val analyzed = analyzedByNumber.getOrPut(rec.number) { normalizer.analyze(rec.number, region) }
              val blocked = blocklistRepository.isPrecomputedBlocked(blockedSnapshot, analyzed.comparisonKey, analyzed.e164)
              if (!blocked) {
                nonBlockedAllowed.add(rec)
              }
              !blocked
            }
          }

          val contactsByRaw = contactsRepository.findContactsForRawNumbers(nonBlockedAllowed.map { it.number })
          val resCtx = AppLocaleManager.localizedContext(context)
          for (rec in visibleRecords) {
            val presentation = rec.presentation
            val isAllowed = presentation == CallLog.Calls.PRESENTATION_ALLOWED && rec.number.isNotBlank()
            val analyzed = if (isAllowed) analyzedByNumber[rec.number] else null
            val key = analyzed?.comparisonKey.orEmpty()
            val e164 = analyzed?.e164.orEmpty()
            val contactMatch = if (isAllowed) contactsByRaw[rec.number] else null

            val formattedNumber = when (presentation) {
              CallLog.Calls.PRESENTATION_RESTRICTED -> resCtx.getString(R.string.call_private_number)
              CallLog.Calls.PRESENTATION_UNKNOWN -> resCtx.getString(R.string.call_unknown_number)
              CallLog.Calls.PRESENTATION_PAYPHONE -> resCtx.getString(R.string.call_payphone_number)
              else -> analyzed?.formatted?.ifBlank { resCtx.getString(R.string.call_unknown_number) }
                ?: resCtx.getString(R.string.call_unknown_number)
            }

            val displayName = if (isAllowed) {
              contactMatch?.displayName
                ?: (if (allowSystemCachedName) rec.cachedName?.takeIf { it.isNotBlank() } else null)
                ?: formattedNumber
            } else {
              formattedNumber
            }

            val isIgnored = rec.type == CallLog.Calls.MISSED_TYPE && (
              rec.id in ignoredCallIds ||
                ignoredCallTracker.isCallLogRowIgnored(
                  rawNumber = if (isAllowed) rec.number else "",
                  presentation = presentation,
                  callDateMillis = rec.date,
                  nowMillis = nowMillis,
                )
              )

            mapped.add(
              CallLogItemUi(
                id = rec.id,
                contactId = contactMatch?.contactId,
                displayName = displayName,
                rawNumber = if (isAllowed) rec.number else "",
                formattedNumber = formattedNumber,
                comparisonKey = key,
                e164Number = e164,
                photoUri = contactMatch?.photoUri,
                direction = if (isIgnored) CallDirection.IGNORED else mapCallDirection(rec.type),
                timestampMillis = rec.date,
                timestampLabel = formatter.format(rec.date),
                durationSeconds = rec.duration,
                simSlot = simManager.resolveSimSlot(rec.phoneAccountId),
                isDialable = isAllowed,
              ),
            )
          }
        }

        val nextKey = if (exhausted || maxRowsToScan != null || (mapped.isEmpty() && guardIterations >= 40)) {
          null
        } else {
          CallLogPageKey(cursorOffset, params.loadSize)
        }
        val prevKey = if (offset <= 0) {
          null
        } else {
          val prevOffset = maxOf(0, offset - params.loadSize)
          val prevSpan = offset - prevOffset
          CallLogPageKey(prevOffset, prevSpan, maxRowsToScan = prevSpan)
        }
        LoadResult.Page(data = mapped, prevKey = prevKey, nextKey = nextKey)
      } catch (e: Exception) {
        LoadResult.Error(e)
      }
    }

  override fun getRefreshKey(state: PagingState<CallLogPageKey, CallLogItemUi>): CallLogPageKey? {
    val anchor = state.anchorPosition ?: return null
    val page = state.closestPageToPosition(anchor) ?: return null
    val startOffset = when {
      page.prevKey != null -> page.prevKey!!.offset + (page.prevKey!!.maxRowsToScan ?: page.prevKey!!.limit)
      page.nextKey != null -> maxOf(0, page.nextKey!!.offset - state.config.pageSize)
      else -> 0
    }
    val adjusted = maxOf(0, startOffset - state.config.initialLoadSize / 2)
    return if (adjusted == 0) null else CallLogPageKey(adjusted, state.config.initialLoadSize)
  }

  private fun buildSelection(
    filter: CallLogFilter,
    query: String,
    contactMatchedNumbers: List<String>,
    allowSystemCachedName: Boolean,
  ): Pair<String?, Array<String>?> {
    val clauses = mutableListOf<String>()
    val args = mutableListOf<String>()
    when (filter) {
      CallLogFilter.ALL -> Unit
      CallLogFilter.MISSED -> {
        clauses += "${CallLog.Calls.TYPE} IN (?, ?)"
        args += CallLog.Calls.MISSED_TYPE.toString()
        args += CallLog.Calls.REJECTED_TYPE.toString()
      }
      CallLogFilter.INCOMING -> {
        clauses += "${CallLog.Calls.TYPE} IN (?, ?)"
        args += CallLog.Calls.INCOMING_TYPE.toString()
        args += CallLog.Calls.ANSWERED_EXTERNALLY_TYPE.toString()
      }
      CallLogFilter.OUTGOING -> {
        clauses += "${CallLog.Calls.TYPE} = ?"
        args += CallLog.Calls.OUTGOING_TYPE.toString()
      }
    }

    val cleanQuery = query.trim()
    if (cleanQuery.isNotEmpty()) {
      val likeQuery = "%${escapeSqlLike(cleanQuery)}%"
      val digitsOnly = cleanQuery.filter { it.isDigit() }
      val matchOrParts = mutableListOf(
        "${CallLog.Calls.NUMBER} LIKE ? ESCAPE '\\'",
      )
      args += CallLog.Calls.PRESENTATION_ALLOWED.toString()
      args += likeQuery
      if (allowSystemCachedName) {
        matchOrParts += "COALESCE(${CallLog.Calls.CACHED_NAME}, '') LIKE ? ESCAPE '\\'"
        args += likeQuery
      }

      if (digitsOnly.isNotEmpty()) {
        matchOrParts += "${CallLog.Calls.NUMBER} LIKE ? ESCAPE '\\'"
        args += "%${escapeSqlLike(digitsOnly)}%"
        if (digitsOnly.length >= 9) {
          matchOrParts += "${CallLog.Calls.NUMBER} LIKE ? ESCAPE '\\'"
          args += "%${escapeSqlLike(digitsOnly.takeLast(9))}"
        }
      }

      val contactKeys = contactMatchedNumbers
        .flatMap { num ->
          val digits = num.filter { it.isDigit() }
          buildList {
            if (digits.length >= 9) add(digits.takeLast(9))
            else if (digits.isNotEmpty()) add(digits)
            if (num.isNotBlank()) add(num.trim())
          }
        }
        .distinct()
        .take(40)
      contactKeys.forEach { suffix ->
        matchOrParts += "${CallLog.Calls.NUMBER} LIKE ? ESCAPE '\\'"
        args += "%${escapeSqlLike(suffix)}"
      }

      clauses += "(${CallLog.Calls.NUMBER_PRESENTATION} = ? AND (${matchOrParts.joinToString(" OR ")}))"
    }

    return if (clauses.isEmpty()) {
      null to null
    } else {
      clauses.joinToString(" AND ") to args.toTypedArray()
    }
  }

  private fun mapCallDirection(type: Int): CallDirection = when (type) {
    CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> CallDirection.INCOMING
    CallLog.Calls.OUTGOING_TYPE -> CallDirection.OUTGOING
    CallLog.Calls.BLOCKED_TYPE -> CallDirection.BLOCKED
    else -> CallDirection.MISSED
  }
}
