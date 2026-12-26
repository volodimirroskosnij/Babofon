package com.babofon.app.data.blocklist

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.BlockedNumberContract
import android.provider.BlockedNumberContract.BlockedNumbers
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.compose.runtime.Immutable
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.phone.PhoneNumberNormalizer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class BlockedNumberItem(
  val id: Long,
  val originalNumber: String,
  val formattedNumber: String,
  val e164Number: String,
)

@Immutable
data class BlockedNumbersSnapshot(
  val keys: Set<String> = emptySet(),
  val e164ByKey: Map<String, Set<String>> = emptyMap(),
)

object BlocklistMatchingPolicy {
  fun isPrecomputedBlocked(
    snapshot: BlockedNumbersSnapshot,
    comparisonKey: String,
    e164: String,
    hasConflictingE164: (String, String) -> Boolean,
  ): Boolean {
    if (comparisonKey.isEmpty() || comparisonKey !in snapshot.keys) return false
    val blockedE164s = snapshot.e164ByKey[comparisonKey]
    if (blockedE164s.isNullOrEmpty() || !e164.startsWith("+")) return true
    return blockedE164s.any { candidate -> !hasConflictingE164(e164, candidate) }
  }

  fun matchesEntryForUnblock(
    targetKey: String,
    targetE164: String,
    entryKey: String,
    entryE164: String,
    hasConflictingE164: (String, String) -> Boolean,
  ): Boolean {
    if (targetKey.isEmpty() || entryKey != targetKey) return false
    return !targetE164.startsWith("+") || !entryE164.startsWith("+") ||
      !hasConflictingE164(targetE164, entryE164)
  }
}

sealed interface BlockActionResult {
  data class Success(val count: Int) : BlockActionResult
  object EmergencyBlocked : BlockActionResult
  object RoleRequired : BlockActionResult
  data class Error(val message: String) : BlockActionResult
}

@Singleton
class BlocklistRepository @Inject constructor(
  @ApplicationContext private val context: Context,
  private val normalizer: PhoneNumberNormalizer,
) {
  private val resolver: ContentResolver = context.contentResolver
  private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })

  private val _blockedSnapshot = MutableStateFlow(BlockedNumbersSnapshot())
  val blockedSnapshotFlow: StateFlow<BlockedNumbersSnapshot> = _blockedSnapshot.asStateFlow()

  @Volatile
  private var cachedSnapshot: BlockedNumbersSnapshot? = null
  @Volatile
  private var observerStarted = false

  fun ensureKeysObserverStarted() {
    if (observerStarted || !canManageBlocklist()) return
    synchronized(this) {
      if (observerStarted || !canManageBlocklist()) return
      observerStarted = true
      repoScope.launch {
        try {
          loadAllBlocked()
          observeChanges().collect {
            if (canManageBlocklist()) {
              loadAllBlocked()
            } else {
              val empty = BlockedNumbersSnapshot()
              cachedSnapshot = empty
              _blockedSnapshot.value = empty
            }
          }
        } finally {
          observerStarted = false
        }
      }
    }
  }

  fun canManageBlocklist(): Boolean =
    runCatching { BlockedNumberContract.canCurrentUserBlockNumbers(context) }.getOrDefault(false)

  suspend fun canManageBlocklistAsync(): Boolean = withContext(Dispatchers.IO) {
    canManageBlocklist().also { allowed ->
      if (allowed) {
        ensureKeysObserverStarted()
      }
    }
  }

  fun isKeyBlocked(snapshot: BlockedNumbersSnapshot, number: String): Boolean {
    if (number.isBlank() || snapshot.keys.isEmpty()) return false
    val region = normalizer.defaultRegion()
    val norm = normalizeLookupKey(number, region)
    val e164 = normalizer.normalizeToE164(number, region)
    return isPrecomputedBlocked(snapshot, norm, e164)
  }

  fun isPrecomputedBlocked(
    snapshot: BlockedNumbersSnapshot,
    comparisonKey: String,
    e164: String,
  ): Boolean = BlocklistMatchingPolicy.isPrecomputedBlocked(
    snapshot = snapshot,
    comparisonKey = comparisonKey,
    e164 = e164,
    hasConflictingE164 = normalizer::hasConflictingE164,
  )

  suspend fun toggleBlockNumbers(numbers: List<String>): Pair<Boolean, BlockActionResult?> =
    withContext(Dispatchers.IO) {
      val clean = numbers.filter { it.isNotBlank() }
      if (clean.isEmpty()) return@withContext false to null
      if (!canManageBlocklist()) return@withContext false to BlockActionResult.RoleRequired
      if (cachedSnapshot == null) {
        loadAllBlocked()
      }
      val blockedNumbers = clean.filter { isBlocked(it) }
      if (blockedNumbers.isNotEmpty()) {
        val allUnblocked = blockedNumbers.all { unblockNumber(it) }
        false to if (allUnblocked) {
          null
        } else {
          BlockActionResult.Error(AppLocaleManager.localizedContext(context).getString(R.string.blocklist_error_failed))
        }
      } else {
        true to blockNumbers(clean)
      }
    }

  suspend fun isBlockedAsync(number: String): Boolean = withContext(Dispatchers.IO) {
    if (number.isBlank() || !canManageBlocklist()) return@withContext false
    if (cachedSnapshot == null) {
      loadAllBlocked()
    }
    isBlocked(number)
  }

  fun isBlocked(number: String): Boolean {
    if (number.isBlank() || !canManageBlocklist()) return false
    val snapshot = cachedSnapshot
    if (snapshot != null && isKeyBlocked(snapshot, number)) {
      return true
    }
    return runCatching { BlockedNumberContract.isBlocked(context, number) }.getOrDefault(false)
  }

  private fun normalizeLookupKey(number: String, region: String = normalizer.defaultRegion()): String =
    normalizer.comparisonKey(number, region).ifEmpty { number.trim().lowercase() }

  @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
  fun observeBlockedNumbers(): Flow<List<BlockedNumberItem>> =
    observeChanges()
      .onStart { emit(Unit) }
      .debounce(150L)
      .mapLatest { loadAllBlocked() }
      .flowOn(Dispatchers.IO)

  suspend fun loadAllBlocked(): List<BlockedNumberItem> = withContext(Dispatchers.IO) {
    if (!canManageBlocklist()) {
      val empty = BlockedNumbersSnapshot()
      cachedSnapshot = empty
      _blockedSnapshot.value = empty
      return@withContext emptyList()
    }
    val result = mutableListOf<BlockedNumberItem>()
    val region = normalizer.defaultRegion()
    val queryResult = runCatching {
      resolver.query(
        BlockedNumbers.CONTENT_URI,
        arrayOf(
          BlockedNumbers.COLUMN_ID,
          BlockedNumbers.COLUMN_ORIGINAL_NUMBER,
          BlockedNumbers.COLUMN_E164_NUMBER,
        ),
        null,
        null,
        "${BlockedNumbers.COLUMN_ID} DESC",
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val id = cursor.getLong(0)
          val original = cursor.getString(1).orEmpty()
          val e164 = cursor.getString(2).orEmpty()
          result.add(
            BlockedNumberItem(
              id = id,
              originalNumber = original,
              formattedNumber = normalizer.formatForDisplay(original.ifBlank { e164 }, region),
              e164Number = e164,
            ),
          )
        }
      }
    }
    if (queryResult.isSuccess) {
      val nextKeys = HashSet<String>(result.size)
      val nextE164ByKey = HashMap<String, MutableSet<String>>(result.size)
      result.forEach { item ->
        val raw = item.originalNumber.ifBlank { item.e164Number }
        val key = normalizeLookupKey(raw, region)
        if (key.isNotEmpty()) {
          nextKeys.add(key)
          val resolvedE164 = item.e164Number.takeIf { it.startsWith("+") }
            ?: normalizer.normalizeToE164(raw, region).takeIf { it.startsWith("+") }
          if (resolvedE164 != null) {
            nextE164ByKey.getOrPut(key) { HashSet() }.add(resolvedE164)
          }
        }
      }
      val nextSnapshot = BlockedNumbersSnapshot(keys = nextKeys, e164ByKey = nextE164ByKey)
      if (cachedSnapshot != nextSnapshot) {
        cachedSnapshot = nextSnapshot
        _blockedSnapshot.value = nextSnapshot
      }
    }
    result
  }

  suspend fun blockNumbers(numbers: List<String>): BlockActionResult = withContext(Dispatchers.IO) {
    if (!canManageBlocklist()) return@withContext BlockActionResult.RoleRequired
    if (cachedSnapshot == null) {
      loadAllBlocked()
    }
    val telephony = context.getSystemService(TelephonyManager::class.java)
    val cleanedNumbers = numbers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val region = normalizer.defaultRegion()
    var blockedCount = 0

    for (raw in cleanedNumbers) {
      val isEmergency = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching { telephony?.isEmergencyNumber(raw) == true }.getOrDefault(false)
      } else {
        @Suppress("DEPRECATION")
        runCatching { PhoneNumberUtils.isEmergencyNumber(raw) }.getOrDefault(false)
      }
      if (isEmergency) {
        if (cleanedNumbers.size == 1) return@withContext BlockActionResult.EmergencyBlocked
        continue
      }
      if (isBlocked(raw)) continue

      val e164 = normalizer.normalizeToE164(raw, region)
      val values = ContentValues().apply {
        put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, raw)
        if (e164.startsWith("+")) {
          put(BlockedNumbers.COLUMN_E164_NUMBER, e164)
        }
      }
      runCatching {
        val inserted = resolver.insert(BlockedNumbers.CONTENT_URI, values)
        if (inserted != null) blockedCount++
      }.onFailure { err ->
        if (cleanedNumbers.size == 1) {
          return@withContext BlockActionResult.Error(
            err.message ?: AppLocaleManager.localizedContext(context).getString(R.string.blocklist_error_failed),
          )
        }
      }
    }
    loadAllBlocked()
    BlockActionResult.Success(blockedCount)
  }

  suspend fun unblockNumber(number: String): Boolean = withContext(Dispatchers.IO) {
    if (!canManageBlocklist() || number.isBlank()) return@withContext false
    val region = normalizer.defaultRegion()
    val targetKey = normalizeLookupKey(number, region)
    val directOk = runCatching { BlockedNumberContract.unblock(context, number) > 0 }.getOrDefault(false)
    val currentItems = loadAllBlocked()

    var deletedByKey = false
    if (targetKey.isNotEmpty()) {
      val targetE164 = normalizer.normalizeToE164(number, region)
      currentItems.filter { item ->
        val raw = item.originalNumber.ifBlank { item.e164Number }
        val entryKey = normalizeLookupKey(raw, region)
        val entryE164 = item.e164Number.takeIf { it.startsWith("+") }
          ?: normalizer.normalizeToE164(raw, region)
        BlocklistMatchingPolicy.matchesEntryForUnblock(
          targetKey = targetKey,
          targetE164 = targetE164,
          entryKey = entryKey,
          entryE164 = entryE164,
          hasConflictingE164 = normalizer::hasConflictingE164,
        )
      }.forEach { item ->
        val removed = runCatching {
          resolver.delete(ContentUris.withAppendedId(BlockedNumbers.CONTENT_URI, item.id), null, null) > 0
        }.getOrDefault(false)
        if (removed) deletedByKey = true
      }
      if (deletedByKey) {
        loadAllBlocked()
      }
    }
    directOk || deletedByKey
  }

  suspend fun unblockById(id: Long): Boolean = withContext(Dispatchers.IO) {
    if (!canManageBlocklist()) return@withContext false
    val ok = runCatching {
      resolver.delete(ContentUris.withAppendedId(BlockedNumbers.CONTENT_URI, id), null, null) > 0
    }.getOrDefault(false)
    loadAllBlocked()
    ok
  }

  private fun observeChanges(): Flow<Unit> = callbackFlow {
    if (!canManageBlocklist()) {
      awaitClose {}
      return@callbackFlow
    }
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
      override fun onChange(selfChange: Boolean) {
        trySend(Unit)
      }
    }
    val registered = runCatching {
      resolver.registerContentObserver(BlockedNumbers.CONTENT_URI, true, observer)
    }.isSuccess
    awaitClose {
      if (registered) {
        runCatching { resolver.unregisterContentObserver(observer) }
      }
    }
  }
}
