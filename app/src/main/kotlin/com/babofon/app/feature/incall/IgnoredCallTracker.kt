package com.babofon.app.feature.incall

import android.provider.CallLog
import com.babofon.app.core.phone.PhoneNumberNormalizer
import javax.inject.Inject
import javax.inject.Singleton

data class IgnoredCallRecord(
  val callId: Int,
  val comparisonKey: String,
  val e164: String,
  val isAnonymous: Boolean,
  val callStartedAtMillis: Long,
  val ignoredAtMillis: Long,
  val endedAtMillis: Long = 0L,
)

object IgnoredCallMatchingPolicy {
  const val SUPPRESSION_WINDOW_MS = 90_000L
  const val MAX_ACTIVE_AGE_MS = 10L * 60L * 1000L
  const val START_TIME_TOLERANCE_MS = 15_000L
  const val END_TIME_TOLERANCE_MS = 15_000L

  fun pruneExpired(records: List<IgnoredCallRecord>, nowMillis: Long): List<IgnoredCallRecord> =
    records.filter { rec ->
      if (rec.endedAtMillis == 0L) {
        nowMillis - rec.ignoredAtMillis <= MAX_ACTIVE_AGE_MS
      } else {
        nowMillis - rec.endedAtMillis <= SUPPRESSION_WINDOW_MS
      }
    }

  fun matchesBroadcastNumber(
    records: List<IgnoredCallRecord>,
    comparisonKey: String,
    e164: String,
    isAnonymous: Boolean,
    nowMillis: Long,
    hasConflictingE164: (String, String) -> Boolean,
  ): Boolean {
    val activeOrRecent = pruneExpired(records, nowMillis)
    return activeOrRecent.any { rec ->
      identityMatches(
        record = rec,
        comparisonKey = comparisonKey,
        e164 = e164,
        isAnonymous = isAnonymous,
        hasConflictingE164 = hasConflictingE164,
      )
    }
  }

  fun matchesCallLogRow(
    records: List<IgnoredCallRecord>,
    comparisonKey: String,
    e164: String,
    isAnonymous: Boolean,
    callDateMillis: Long,
    nowMillis: Long,
    hasConflictingE164: (String, String) -> Boolean,
  ): Boolean {
    val activeOrRecent = pruneExpired(records, nowMillis)
    return activeOrRecent.any { rec ->
      if (!identityMatches(rec, comparisonKey, e164, isAnonymous, hasConflictingE164)) {
        return@any false
      }
      val minAllowedDate = rec.callStartedAtMillis - START_TIME_TOLERANCE_MS
      if (callDateMillis < minAllowedDate) return@any false
      if (rec.endedAtMillis > 0L && callDateMillis > rec.endedAtMillis + END_TIME_TOLERANCE_MS) {
        return@any false
      }
      true
    }
  }

  private fun identityMatches(
    record: IgnoredCallRecord,
    comparisonKey: String,
    e164: String,
    isAnonymous: Boolean,
    hasConflictingE164: (String, String) -> Boolean,
  ): Boolean {
    if (isAnonymous) {
      return record.isAnonymous
    }
    if (record.isAnonymous || record.comparisonKey.isEmpty() || comparisonKey.isEmpty()) {
      return false
    }
    if (record.comparisonKey != comparisonKey) return false
    return !hasConflictingE164(e164, record.e164)
  }
}

object MissedCallNotificationPolicy {
  const val RECENT_IGNORE_RACE_WINDOW_MS = 20_000L

  /**
   * Decides whether Telecom's missed-call broadcast should post a fresh alert for [remainingRegular].
   * Suppresses re-alerting for older unread regular missed calls whenever the newest event was ignored
   * (including multi-missed broadcasts where Telecom omits EXTRA_NOTIFICATION_PHONE_NUMBER or when
   * CallController already marked the ignored call log row as read).
   */
  fun shouldPostMissedAlert(
    broadcastIsIgnored: Boolean,
    ignoredTimestampsMillis: List<Long>,
    regularTimestampsMillis: List<Long>,
    latestRecentIgnoredStartedAtMillis: Long? = null,
    latestRecentIgnoredEventAtMillis: Long? = null,
    nowMillis: Long = System.currentTimeMillis(),
  ): Boolean {
    if (regularTimestampsMillis.isEmpty()) return false
    val newestRegular = regularTimestampsMillis.max()
    val newestIgnored = ignoredTimestampsMillis.maxOrNull()

    if (newestIgnored != null && newestIgnored >= newestRegular) {
      return false
    }

    if (broadcastIsIgnored) {
      // Broadcast explicitly matched a recently ignored caller. Only notify if a strictly newer regular
      // call arrived after the ignored call started.
      val ref = newestIgnored ?: latestRecentIgnoredStartedAtMillis ?: return false
      return newestRegular > ref + IgnoredCallMatchingPolicy.START_TIME_TOLERANCE_MS
    }

    // Even when Telecom omits the phone number (count > 1) and CallController already cleaned up the
    // ignored call log entry, do not re-alert for strictly older unread regular calls.
    if (
      latestRecentIgnoredEventAtMillis != null &&
      latestRecentIgnoredStartedAtMillis != null &&
      (nowMillis - latestRecentIgnoredEventAtMillis) in 0L..RECENT_IGNORE_RACE_WINDOW_MS &&
      newestRegular < latestRecentIgnoredStartedAtMillis - IgnoredCallMatchingPolicy.START_TIME_TOLERANCE_MS
    ) {
      return false
    }

    return true
  }
}

/**
 * Tracks incoming calls that the user chose to ignore so missed-call notifications
 * are reliably suppressed even after the Telecom call object is destroyed.
 */
@Singleton
class IgnoredCallTracker @Inject constructor(
  private val normalizer: PhoneNumberNormalizer,
) {
  private val lock = Any()
  private val records = ArrayList<IgnoredCallRecord>()

  fun markIgnored(
    callId: Int,
    rawNumber: String,
    isAnonymous: Boolean,
    callStartedAtMillis: Long,
    nowMillis: Long = System.currentTimeMillis(),
  ) {
    val cleanNumber = rawNumber.trim()
    val effectiveAnonymous = isAnonymous || cleanNumber.isEmpty()
    val region = normalizer.defaultRegion()
    val analyzed = if (effectiveAnonymous) null else normalizer.analyze(cleanNumber, region)
    val record = IgnoredCallRecord(
      callId = callId,
      comparisonKey = analyzed?.comparisonKey.orEmpty(),
      e164 = analyzed?.e164.orEmpty(),
      isAnonymous = effectiveAnonymous,
      callStartedAtMillis = callStartedAtMillis.takeIf { it > 0L } ?: nowMillis,
      ignoredAtMillis = nowMillis,
      endedAtMillis = 0L,
    )
    synchronized(lock) {
      pruneLocked(nowMillis)
      records.removeAll { it.callId == callId && it.endedAtMillis == 0L }
      records.add(record)
    }
  }

  fun markAnswered(callId: Int) {
    synchronized(lock) {
      records.removeAll { it.callId == callId && it.endedAtMillis == 0L }
    }
  }

  fun markEnded(callId: Int, nowMillis: Long = System.currentTimeMillis()): Boolean {
    synchronized(lock) {
      pruneLocked(nowMillis)
      var updated = false
      for (i in records.indices) {
        val rec = records[i]
        if (rec.callId == callId && rec.endedAtMillis == 0L) {
          records[i] = rec.copy(endedAtMillis = nowMillis)
          updated = true
        }
      }
      return updated
    }
  }

  fun markAllActiveEnded(nowMillis: Long = System.currentTimeMillis()): Boolean {
    synchronized(lock) {
      pruneLocked(nowMillis)
      var updated = false
      for (i in records.indices) {
        val rec = records[i]
        if (rec.endedAtMillis == 0L) {
          records[i] = rec.copy(endedAtMillis = nowMillis)
          updated = true
        }
      }
      return updated
    }
  }

  fun isBroadcastForIgnoredCall(
    rawNumber: String?,
    count: Int = 1,
    nowMillis: Long = System.currentTimeMillis(),
  ): Boolean {
    val clean = rawNumber?.trim().orEmpty()
    // Telecom omits EXTRA_NOTIFICATION_PHONE_NUMBER when count > 1; do not misclassify that as an anonymous call.
    if (clean.isEmpty() && count > 1) return false
    val isAnonymous = clean.isEmpty()
    val region = normalizer.defaultRegion()
    val analyzed = if (isAnonymous) null else normalizer.analyze(clean, region)
    val snapshot = synchronized(lock) {
      pruneLocked(nowMillis)
      records.toList()
    }
    return IgnoredCallMatchingPolicy.matchesBroadcastNumber(
      records = snapshot,
      comparisonKey = analyzed?.comparisonKey.orEmpty(),
      e164 = analyzed?.e164.orEmpty(),
      isAnonymous = isAnonymous,
      nowMillis = nowMillis,
      hasConflictingE164 = normalizer::hasConflictingE164,
    )
  }

  fun isCallLogRowIgnored(
    rawNumber: String,
    presentation: Int,
    callDateMillis: Long,
    nowMillis: Long = System.currentTimeMillis(),
  ): Boolean {
    val clean = rawNumber.trim()
    val isAnonymous = presentation != CallLog.Calls.PRESENTATION_ALLOWED || clean.isEmpty()
    val region = normalizer.defaultRegion()
    val analyzed = if (isAnonymous) null else normalizer.analyze(clean, region)
    val snapshot = synchronized(lock) {
      pruneLocked(nowMillis)
      records.toList()
    }
    return IgnoredCallMatchingPolicy.matchesCallLogRow(
      records = snapshot,
      comparisonKey = analyzed?.comparisonKey.orEmpty(),
      e164 = analyzed?.e164.orEmpty(),
      isAnonymous = isAnonymous,
      callDateMillis = callDateMillis,
      nowMillis = nowMillis,
      hasConflictingE164 = normalizer::hasConflictingE164,
    )
  }

  fun latestRecentIgnoredRecord(nowMillis: Long = System.currentTimeMillis()): IgnoredCallRecord? =
    synchronized(lock) {
      pruneLocked(nowMillis)
      records.maxByOrNull { maxOf(it.endedAtMillis, it.ignoredAtMillis) }
    }

  private fun pruneLocked(nowMillis: Long) {
    val kept = IgnoredCallMatchingPolicy.pruneExpired(records, nowMillis)
    if (kept.size != records.size) {
      records.clear()
      records.addAll(kept)
    }
  }
}
