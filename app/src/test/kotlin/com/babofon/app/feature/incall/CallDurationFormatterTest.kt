package com.babofon.app.feature.incall

import org.junit.Assert.assertEquals
import org.junit.Test

class CallDurationFormatterTest {

  @Test
  fun formatSeconds_formatsMinutesAndHours() {
    assertEquals("00:00", CallDurationFormatter.formatSeconds(0L))
    assertEquals("00:05", CallDurationFormatter.formatSeconds(5L))
    assertEquals("02:15", CallDurationFormatter.formatSeconds(135L))
    assertEquals("1:01:05", CallDurationFormatter.formatSeconds(3665L))
    assertEquals("00:00", CallDurationFormatter.formatSeconds(-10L))
  }
}
