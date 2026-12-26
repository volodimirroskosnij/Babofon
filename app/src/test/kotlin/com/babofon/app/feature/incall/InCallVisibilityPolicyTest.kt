package com.babofon.app.feature.incall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InCallVisibilityPolicyTest {

  @Test
  fun shouldHideIgnoredCall_exhaustiveTruthTable() {
    val ignored = setOf(7, 11)
    for (callId in listOf(7, 8)) {
      for (isRinging in listOf(false, true)) {
        for (isDisc in listOf(false, true)) {
          val expected = (callId in ignored) && (isRinging || isDisc)
          assertEquals(
            "callId=$callId ringing=$isRinging disc=$isDisc",
            expected,
            InCallVisibilityPolicy.shouldHideIgnoredCall(callId, isRinging, isDisc, ignored),
          )
        }
      }
    }
  }

  @Test
  fun nextDismissUiSeq_incrementsOnlyWhenDismissRequestedAndNoVisibleCallsRemain() {
    assertEquals(1L, InCallVisibilityPolicy.nextDismissUiSeq(0L, dismissIfEmpty = true, visibleCallsEmpty = true))
    assertEquals(2L, InCallVisibilityPolicy.nextDismissUiSeq(1L, dismissIfEmpty = true, visibleCallsEmpty = true))
    assertEquals(5L, InCallVisibilityPolicy.nextDismissUiSeq(5L, dismissIfEmpty = true, visibleCallsEmpty = false))
    assertEquals(5L, InCallVisibilityPolicy.nextDismissUiSeq(5L, dismissIfEmpty = false, visibleCallsEmpty = true))
    assertEquals(5L, InCallVisibilityPolicy.nextDismissUiSeq(5L, dismissIfEmpty = false, visibleCallsEmpty = false))
  }

  @Test
  fun shouldAutoSilenceUnknownCaller_exhaustive16RowTruthTable() {
    for (silentEnabled in listOf(false, true)) {
      for (isRinging in listOf(false, true)) {
        for (isEmergency in listOf(false, true)) {
          for (isSavedContact in listOf(false, true)) {
            val expected = silentEnabled && isRinging && !isEmergency && !isSavedContact
            assertEquals(
              "silent=$silentEnabled ringing=$isRinging emergency=$isEmergency contact=$isSavedContact",
              expected,
              InCallVisibilityPolicy.shouldAutoSilenceUnknownCaller(
                silentUnknownEnabled = silentEnabled,
                isRinging = isRinging,
                isEmergencyCallback = isEmergency,
                isSavedContact = isSavedContact,
              ),
            )
          }
        }
      }
    }
  }
}
