package com.babofon.app.feature.incall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IgnoredCallMatchingPolicyTest {

  private fun conflicts(a: String, b: String): Boolean =
    a.startsWith("+") && b.startsWith("+") && a != b

  @Test
  fun matchesCallLogRow_matchesRingStartBeforeIgnoreAndRejectsSubsequentNewCall() {
    val ignored = IgnoredCallRecord(
      callId = 1,
      comparisonKey = "671234567",
      e164 = "+380671234567",
      isAnonymous = false,
      callStartedAtMillis = 100_000L,
      ignoredAtMillis = 108_000L,
      endedAtMillis = 130_000L,
    )

    // CallLog DATE reflects ring start (100_000L), evaluated right after disconnect (131_000L)
    assertTrue(
      IgnoredCallMatchingPolicy.matchesCallLogRow(
        records = listOf(ignored),
        comparisonKey = "671234567",
        e164 = "+380671234567",
        isAnonymous = false,
        callDateMillis = 100_000L,
        nowMillis = 131_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )

    // A later non-ignored call from the same caller starting 25s after the ignored call ended
    assertFalse(
      IgnoredCallMatchingPolicy.matchesCallLogRow(
        records = listOf(ignored),
        comparisonKey = "671234567",
        e164 = "+380671234567",
        isAnonymous = false,
        callDateMillis = 155_000L,
        nowMillis = 160_000L,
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
  fun matchesBroadcastNumber_supportsAnonymousAndExpiresAfterWindow() {
    val anon = IgnoredCallRecord(
      callId = 2,
      comparisonKey = "",
      e164 = "",
      isAnonymous = true,
      callStartedAtMillis = 50_000L,
      ignoredAtMillis = 55_000L,
      endedAtMillis = 70_000L,
    )

    assertTrue(
      IgnoredCallMatchingPolicy.matchesBroadcastNumber(
        records = listOf(anon),
        comparisonKey = "",
        e164 = "",
        isAnonymous = true,
        nowMillis = 70_000L + 10_000L,
        hasConflictingE164 = ::conflicts,
      ),
    )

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

    val expiredNow = 70_000L + IgnoredCallMatchingPolicy.SUPPRESSION_WINDOW_MS + 1L
    assertEquals(0, IgnoredCallMatchingPolicy.pruneExpired(listOf(anon), expiredNow).size)
  }
}
