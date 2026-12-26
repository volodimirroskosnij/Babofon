package com.babofon.app.feature.messages

import com.babofon.app.core.phone.PhoneNumberNormalizer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsThreadRouteMatcherTest {

  private val normalizer = PhoneNumberNormalizer()

  private fun isSame(
    routeTid: Long,
    routeAddr: String,
    curTid: Long,
    curAddr: String,
  ): Boolean = SmsThreadRouteMatcher.isSameThread(
    routeThreadId = routeTid,
    routeAddress = routeAddr,
    currentThreadId = curTid,
    currentAddress = curAddr,
    comparisonKeyOf = { normalizer.comparisonKey(it, "UA") },
    e164Of = { normalizer.normalizeToE164(it, "UA") },
    hasConflictingE164 = normalizer::hasConflictingE164,
  )

  @Test
  fun positiveThreadId_matchesOnlyWhenEqual() {
    assertTrue(isSame(routeTid = 42L, routeAddr = "", curTid = 42L, curAddr = "+380671234567"))
    assertFalse(isSame(routeTid = 42L, routeAddr = "+380671234567", curTid = 99L, curAddr = "+380671234567"))
    assertFalse(isSame(routeTid = 42L, routeAddr = "", curTid = -1L, curAddr = ""))
  }

  @Test
  fun addressOpenedRoute_stillMatchesAfterThreadIdResolves_preservingDrafts() {
    // Regression test for Bug C2: rotating or navigating back while opened via threadId=-1L + address
    assertTrue(isSame(routeTid = -1L, routeAddr = "+380671234567", curTid = 42L, curAddr = "+380671234567"))
    assertTrue(isSame(routeTid = -1L, routeAddr = "067 123 45 67", curTid = 42L, curAddr = "+380671234567"))
    assertTrue(isSame(routeTid = -1L, routeAddr = "Monobank", curTid = 55L, curAddr = "monobank"))
  }

  @Test
  fun differentAddressesOrConflictingCountries_doNotMatch() {
    assertFalse(isSame(routeTid = -1L, routeAddr = "+380671234567", curTid = 42L, curAddr = "+380501112233"))
    assertFalse(isSame(routeTid = -1L, routeAddr = "+12125550199", curTid = 42L, curAddr = "+380125550199"))
    assertFalse(isSame(routeTid = -1L, routeAddr = "", curTid = 42L, curAddr = "+380671234567"))
    assertTrue(isSame(routeTid = -1L, routeAddr = "", curTid = -1L, curAddr = ""))
  }
}
