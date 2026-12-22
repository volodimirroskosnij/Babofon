package com.babofon.app.feature.incall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InCallVisibilityPolicyTest {

  @Test
  fun shouldHideIgnoredCall_hidesWhileRingingAndDuringDisconnect_unhidesOnActive() {
    val ignored = setOf(7)

    assertTrue(
      InCallVisibilityPolicy.shouldHideIgnoredCall(
        callId = 7,
        isRinging = true,
        isDisconnectingOrDisconnected = false,
        ignoredCallIds = ignored,
      ),
    )
    assertTrue(
      InCallVisibilityPolicy.shouldHideIgnoredCall(
        callId = 7,
        isRinging = false,
        isDisconnectingOrDisconnected = true,
        ignoredCallIds = ignored,
      ),
    )
    assertFalse(
      InCallVisibilityPolicy.shouldHideIgnoredCall(
        callId = 7,
        isRinging = false,
        isDisconnectingOrDisconnected = false,
        ignoredCallIds = ignored,
      ),
    )
    assertFalse(
      InCallVisibilityPolicy.shouldHideIgnoredCall(
        callId = 8,
        isRinging = true,
        isDisconnectingOrDisconnected = true,
        ignoredCallIds = ignored,
      ),
    )
  }

  @Test
  fun nextDismissUiSeq_incrementsOnlyWhenDismissRequestedAndNoVisibleCallsRemain() {
    assertEquals(1L, InCallVisibilityPolicy.nextDismissUiSeq(0L, dismissIfEmpty = true, visibleCallsEmpty = true))
    assertEquals(5L, InCallVisibilityPolicy.nextDismissUiSeq(5L, dismissIfEmpty = true, visibleCallsEmpty = false))
    assertEquals(5L, InCallVisibilityPolicy.nextDismissUiSeq(5L, dismissIfEmpty = false, visibleCallsEmpty = true))
  }

  @Test
  fun shouldAutoSilenceUnknownCaller_onlySilencesNonContactNonEmergencyRingingWhenEnabled() {
    assertTrue(
      InCallVisibilityPolicy.shouldAutoSilenceUnknownCaller(
        silentUnknownEnabled = true,
        isRinging = true,
        isEmergencyCallback = false,
        isSavedContact = false,
      ),
    )
    assertFalse(
      InCallVisibilityPolicy.shouldAutoSilenceUnknownCaller(
        silentUnknownEnabled = false,
        isRinging = true,
        isEmergencyCallback = false,
        isSavedContact = false,
      ),
    )
    assertFalse(
      InCallVisibilityPolicy.shouldAutoSilenceUnknownCaller(
        silentUnknownEnabled = true,
        isRinging = true,
        isEmergencyCallback = false,
        isSavedContact = true,
      ),
    )
    assertFalse(
      InCallVisibilityPolicy.shouldAutoSilenceUnknownCaller(
        silentUnknownEnabled = true,
        isRinging = true,
        isEmergencyCallback = true,
        isSavedContact = false,
      ),
    )
    assertFalse(
      InCallVisibilityPolicy.shouldAutoSilenceUnknownCaller(
        silentUnknownEnabled = true,
        isRinging = false,
        isEmergencyCallback = false,
        isSavedContact = false,
      ),
    )
  }
}
