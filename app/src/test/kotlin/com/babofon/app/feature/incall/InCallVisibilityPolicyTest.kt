package com.babofon.app.feature.incall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InCallVisibilityPolicyTest {

  @Test
  fun shouldHideRingingCall_hidesOnlyIgnoredCallWhileRinging() {
    val ignored = setOf(7)

    assertTrue(InCallVisibilityPolicy.shouldHideRingingCall(callId = 7, isRinging = true, ignoredCallIds = ignored))
    assertFalse(InCallVisibilityPolicy.shouldHideRingingCall(callId = 7, isRinging = false, ignoredCallIds = ignored))
    assertFalse(InCallVisibilityPolicy.shouldHideRingingCall(callId = 8, isRinging = true, ignoredCallIds = ignored))
  }

  @Test
  fun nextDismissUiSeq_incrementsOnlyWhenDismissRequestedAndNoVisibleCallsRemain() {
    assertEquals(1L, InCallVisibilityPolicy.nextDismissUiSeq(0L, dismissIfEmpty = true, visibleCallsEmpty = true))
    assertEquals(5L, InCallVisibilityPolicy.nextDismissUiSeq(5L, dismissIfEmpty = true, visibleCallsEmpty = false))
    assertEquals(5L, InCallVisibilityPolicy.nextDismissUiSeq(5L, dismissIfEmpty = false, visibleCallsEmpty = true))
  }
}
