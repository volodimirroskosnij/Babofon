package com.babofon.app.feature.incall

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedCallNotificationPolicyTest {

  @Test
  fun emptyRegularList_neverPostsNotification() {
    assertFalse(
      MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = false,
        ignoredTimestampsMillis = emptyList(),
        regularTimestampsMillis = emptyList(),
      ),
    )
  }

  @Test
  fun normalRegularMissedCall_postsNotification() {
    assertTrue(
      MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = false,
        ignoredTimestampsMillis = emptyList(),
        regularTimestampsMillis = listOf(100_000L),
        nowMillis = 101_000L,
      ),
    )
  }

  @Test
  fun broadcastForIgnoredCall_suppressesOlderUnreadRegularCalls() {
    // Regression test for Bug B1: retry found ignored call, or older unread regular exists
    assertFalse(
      MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = true,
        ignoredTimestampsMillis = listOf(200_000L),
        regularTimestampsMillis = listOf(100_000L),
        latestRecentIgnoredStartedAtMillis = 198_000L,
        latestRecentIgnoredEventAtMillis = 200_000L,
        nowMillis = 201_000L,
      ),
    )

    // Even if CallController already marked the ignored row read before retry ran
    assertFalse(
      MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = true,
        ignoredTimestampsMillis = emptyList(),
        regularTimestampsMillis = listOf(100_000L),
        latestRecentIgnoredStartedAtMillis = 198_000L,
        latestRecentIgnoredEventAtMillis = 200_000L,
        nowMillis = 201_000L,
      ),
    )
  }

  @Test
  fun multiMissedBroadcastWithoutPhoneNumber_suppressesWhenNewestWasIgnoredOrJustCleanedUp() {
    // Regression test for Bug B1 (count > 1 => Telecom omits phone number => broadcastIsIgnored=false)
    assertFalse(
      MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = false,
        ignoredTimestampsMillis = listOf(200_000L),
        regularTimestampsMillis = listOf(100_000L),
        nowMillis = 201_000L,
      ),
    )

    // Race: CallController marked the ignored row read 2s ago before MissedCallNotificationReceiver queried
    assertFalse(
      MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = false,
        ignoredTimestampsMillis = emptyList(),
        regularTimestampsMillis = listOf(100_000L),
        latestRecentIgnoredStartedAtMillis = 195_000L,
        latestRecentIgnoredEventAtMillis = 199_000L,
        nowMillis = 201_000L,
      ),
    )
  }

  @Test
  fun genuineNewRegularCallAfterEarlierIgnoredCall_doesPostNotification() {
    assertTrue(
      MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = false,
        ignoredTimestampsMillis = listOf(100_000L),
        regularTimestampsMillis = listOf(250_000L),
        latestRecentIgnoredStartedAtMillis = 98_000L,
        latestRecentIgnoredEventAtMillis = 100_000L,
        nowMillis = 251_000L,
      ),
    )

    // Even if broadcast matched an ignored number, a strictly newer regular call after tolerance notifies
    assertTrue(
      MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = true,
        ignoredTimestampsMillis = emptyList(),
        regularTimestampsMillis = listOf(250_000L),
        latestRecentIgnoredStartedAtMillis = 100_000L,
        latestRecentIgnoredEventAtMillis = 110_000L,
        nowMillis = 251_000L,
      ),
    )
  }
}
