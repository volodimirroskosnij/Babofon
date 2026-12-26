package com.babofon.app.feature.incall

import com.babofon.app.core.phone.PhoneNumberNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IgnoredCallTrackerTest {

  private val normalizer = PhoneNumberNormalizer()

  @Test
  fun lifecycle_markIgnoredBroadcastAndCallLogMatchThenMarkEndedAndExpire() {
    val tracker = IgnoredCallTracker(normalizer)
    val t0 = 1_000_000L

    tracker.markIgnored(
      callId = 10,
      rawNumber = "+380671234567",
      isAnonymous = false,
      callStartedAtMillis = t0,
      nowMillis = t0 + 3_000L,
    )

    // Matches local formatting & E.164 on count=1 broadcast
    assertTrue(tracker.isBroadcastForIgnoredCall("067 123 45 67", count = 1, nowMillis = t0 + 5_000L))
    assertTrue(tracker.isBroadcastForIgnoredCall("+380671234567", count = 1, nowMillis = t0 + 5_000L))
    // Does NOT match different caller or cross-country last-9 collision
    assertFalse(tracker.isBroadcastForIgnoredCall("+380501112233", count = 1, nowMillis = t0 + 5_000L))
    assertFalse(tracker.isBroadcastForIgnoredCall("+480671234567", count = 1, nowMillis = t0 + 5_000L))
    // count > 1 with null number must NOT misclassify as anonymous
    assertFalse(tracker.isBroadcastForIgnoredCall(null, count = 2, nowMillis = t0 + 5_000L))

    assertTrue(tracker.markEnded(10, nowMillis = t0 + 25_000L))
    // Second markEnded returns false (already ended)
    assertFalse(tracker.markEnded(10, nowMillis = t0 + 26_000L))

    // CallLog row (PRESENTATION_ALLOWED = 1) matches within suppression window
    assertTrue(
      tracker.isCallLogRowIgnored(
        rawNumber = "0671234567",
        presentation = 1,
        callDateMillis = t0,
        nowMillis = t0 + 30_000L,
      ),
    )
    // Subsequent fresh ring 30s after ended is NOT treated as ignored
    assertFalse(
      tracker.isCallLogRowIgnored(
        rawNumber = "0671234567",
        presentation = 1,
        callDateMillis = t0 + 55_000L,
        nowMillis = t0 + 60_000L,
      ),
    )

    val latest = tracker.latestRecentIgnoredRecord(t0 + 30_000L)
    assertNotNull(latest)
    assertEquals(10, latest!!.callId)

    // After suppression window expires, record is pruned
    val expired = t0 + 25_000L + IgnoredCallMatchingPolicy.SUPPRESSION_WINDOW_MS + 100L
    assertNull(tracker.latestRecentIgnoredRecord(expired))
    assertFalse(tracker.isBroadcastForIgnoredCall("+380671234567", count = 1, nowMillis = expired))
  }

  @Test
  fun markAnswered_removesActiveIgnoredRecordImmediately() {
    val tracker = IgnoredCallTracker(normalizer)
    val t0 = 2_000_000L
    tracker.markIgnored(callId = 20, rawNumber = "+380671234567", isAnonymous = false, callStartedAtMillis = t0, nowMillis = t0)
    assertTrue(tracker.isBroadcastForIgnoredCall("+380671234567", count = 1, nowMillis = t0 + 1_000L))

    tracker.markAnswered(20)
    assertFalse(tracker.isBroadcastForIgnoredCall("+380671234567", count = 1, nowMillis = t0 + 2_000L))
    assertNull(tracker.latestRecentIgnoredRecord(t0 + 2_000L))
  }

  @Test
  fun anonymousCallsAndMarkAllActiveEnded_workCleanly() {
    val tracker = IgnoredCallTracker(normalizer)
    val t0 = 3_000_000L
    tracker.markIgnored(callId = 30, rawNumber = "", isAnonymous = true, callStartedAtMillis = t0, nowMillis = t0)

    assertTrue(tracker.isBroadcastForIgnoredCall(null, count = 1, nowMillis = t0 + 2_000L))
    assertFalse(tracker.isBroadcastForIgnoredCall(null, count = 2, nowMillis = t0 + 2_000L))
    assertTrue(
      tracker.isCallLogRowIgnored(
        rawNumber = "",
        presentation = 2, // PRESENTATION_RESTRICTED
        callDateMillis = t0,
        nowMillis = t0 + 5_000L,
      ),
    )

    assertTrue(tracker.markAllActiveEnded(nowMillis = t0 + 10_000L))
    assertFalse(tracker.markAllActiveEnded(nowMillis = t0 + 11_000L))
  }
}
