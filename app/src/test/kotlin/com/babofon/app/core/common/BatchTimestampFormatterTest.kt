package com.babofon.app.core.common

import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

class BatchTimestampFormatterTest {

  @Test
  fun formatsTodayWithTimeOnlyAndYesterdayWithDateAndTime() {
    val noonToday = Calendar.getInstance().apply {
      set(Calendar.HOUR_OF_DAY, 12)
      set(Calendar.MINUTE, 30)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val sameDayEarlier = noonToday - 2 * 60 * 60 * 1000L
    val yesterday = noonToday - 24 * 60 * 60 * 1000L

    val formatter = BatchTimestampFormatter(noonToday)
    val expectedTimeOnly = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(sameDayEarlier))
    val expectedDateTime = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(yesterday))

    assertTrue(formatter.format(sameDayEarlier) == expectedTimeOnly)
    assertTrue(formatter.format(yesterday) == expectedDateTime)
  }
}
