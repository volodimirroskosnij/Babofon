package com.babofon.app.feature.incall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IgnoredCallMatchingPolicyTest {

  private fun conflicts(a: String, b: String): Boolean =
    a.startsWith("+") && b.startsWith("+") && a != b

  @Test
  fun matchesCallLogRow_matchesRingStartBeforeIgnoreAndRespectsStartAndEndTolerances() {
    val ignored = IgnoredCallRecord(
      callId = 1,
      comparisonKey = "671234567",
      e164 = "+380671234567",
      isAnonymous = false,
      callStartedAtMillis = 100_000L,
      ignoredAtMillis = 108_000L,
      endedAtMillis = 130_000L,
    )

    // Exact start time and lower boundary (start - tolerance)
    assertTrue(
      IgnoredCallMatchingPolicy.matchesCallLogRow(
        records = listOf(ignored),
        comparisonKey = "671234567",
        e164 = "+380671234567",
        isAnonymous = false,
        callDateMillis = 100_000L - IgnoredCallMatchingPolicy.START_TIME_TOLERANCE_MS,
        nowMillis = 131_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )

    // Strictly before lower tolerance must NOT match an older missed call
    assertFalse(
      IgnoredCallMatchingPolicy.matchesCallLogRow(
        records = listOf(ignored),
        comparisonKey = "671234567",
        e164 = "+380671234567",
        isAnonymous = false,
        callDateMillis = 100_000L - IgnoredCallMatchingPolicy.START_TIME_TOLERANCE_MS - 1L,
        nowMillis = 131_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )

    // Upper boundary (end + tolerance) matches, 1ms beyond does not
    assertTrue(
      IgnoredCallMatchingPolicy.matchesCallLogRow(
        records = listOf(ignored),
        comparisonKey = "671234567",
        e164 = "+380671234567",
        isAnonymous = false,
        callDateMillis = 130_000L + IgnoredCallMatchingPolicy.END_TIME_TOLERANCE_MS,
        nowMillis = 150_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )
    assertFalse(
      IgnoredCallMatchingPolicy.matchesCallLogRow(
        records = listOf(ignored),
        comparisonKey = "671234567",
        e164 = "+380671234567",
        isAnonymous = false,
        callDateMillis = 130_000L + IgnoredCallMatchingPolicy.END_TIME_TOLERANCE_MS + 1L,
        nowMillis = 150_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )

    // Different country code with identical last-9 digits must NOT match
    assertFalse(
      IgnoredCallMatchingPolicy.matchesCallLogRow(
        records = listOf(ignored),
        comparisonKey = "671234567",
        e164 = "+48671234567",
        isAnonymous = false,
        callDateMillis = 100_000L,
        nowMillis = 131_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )
  }

  @Test
  fun matchesBroadcastNumber_supportsAnonymousActiveExpiryAndMultipleRecords() {
    val active = IgnoredCallRecord(
      callId = 1,
      comparisonKey = "501112233",
      e164 = "+380501112233",
      isAnonymous = false,
      callStartedAtMillis = 50_000L,
      ignoredAtMillis = 55_000L,
      endedAtMillis = 0L,
    )
    val anon = IgnoredCallRecord(
      callId = 2,
      comparisonKey = "",
      e164 = "",
      isAnonymous = true,
      callStartedAtMillis = 50_000L,
      ignoredAtMillis = 55_000L,
      endedAtMillis = 70_000L,
    )

    // Both active numbered and ended anonymous match within windows
    assertTrue(
      IgnoredCallMatchingPolicy.matchesBroadcastNumber(
        records = listOf(active, anon),
        comparisonKey = "",
        e164 = "",
        isAnonymous = true,
        nowMillis = 70_000L + 10_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )
    assertTrue(
      IgnoredCallMatchingPolicy.matchesBroadcastNumber(
        records = listOf(active, anon),
        comparisonKey = "501112233",
        e164 = "",
        isAnonymous = false,
        nowMillis = 70_000L + 10_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )

    // Numbered query never matches anonymous record alone
    assertFalse(
      IgnoredCallMatchingPolicy.matchesBroadcastNumber(
        records = listOf(anon),
        comparisonKey = "671234567",
        e164 = "+380671234567",
        isAnonymous = false,
        nowMillis = 70_000L + 10_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )

    // Ended record expires after SUPPRESSION_WINDOW_MS; active record expires after MAX_ACTIVE_AGE_MS
    val expiredEnded = 70_000L + IgnoredCallMatchingPolicy.SUPPRESSION_WINDOW_MS + 1L
    assertEquals(listOf(active), IgnoredCallMatchingPolicy.pruneExpired(listOf(active, anon), expiredEnded))

    val expiredActive = 55_000L + IgnoredCallMatchingPolicy.MAX_ACTIVE_AGE_MS + 1L
    assertEquals(0, IgnoredCallMatchingPolicy.pruneExpired(listOf(active, anon), expiredActive).size)
  }
}
