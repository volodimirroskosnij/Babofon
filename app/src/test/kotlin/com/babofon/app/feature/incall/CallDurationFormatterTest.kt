package com.babofon.app.feature.incall

import org.junit.Assert.assertEquals
import org.junit.Test

class CallDurationFormatterTest {

  @Test
  fun formatSeconds_handlesZeroSecondsMinutesHoursAndNegatives() {
    assertEquals("00:00", CallDurationFormatter.formatSeconds(0L))
    assertEquals("00:01", CallDurationFormatter.formatSeconds(1L))
    assertEquals("00:05", CallDurationFormatter.formatSeconds(5L))
    assertEquals("00:59", CallDurationFormatter.formatSeconds(59L))
    assertEquals("01:00", CallDurationFormatter.formatSeconds(60L))
    assertEquals("02:15", CallDurationFormatter.formatSeconds(135L))
    assertEquals("59:59", CallDurationFormatter.formatSeconds(3599L))
    assertEquals("1:00:00", CallDurationFormatter.formatSeconds(3600L))
    assertEquals("1:01:05", CallDurationFormatter.formatSeconds(3665L))
    assertEquals("10:00:00", CallDurationFormatter.formatSeconds(36000L))
    assertEquals("00:00", CallDurationFormatter.formatSeconds(-10L))
    assertEquals("00:00", CallDurationFormatter.formatSeconds(Long.MIN_VALUE))
  }
}
