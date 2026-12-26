package com.babofon.app.core.common

import org.junit.Assert.assertEquals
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

    assertEquals(expectedTimeOnly, formatter.format(sameDayEarlier))
    assertEquals(expectedDateTime, formatter.format(yesterday))
  }

  @Test
  fun handlesExactMidnightBoundaryOlderDatesAndRepeatedReuse() {
    val startOfToday = Calendar.getInstance().apply {
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val oneMsBeforeMidnight = startOfToday - 1L
    val now = startOfToday + 10 * 60 * 60 * 1000L
    val lastYear = startOfToday - 365L * 24L * 60L * 60L * 1000L

    val formatter = BatchTimestampFormatter(now)
    val timeFmt = DateFormat.getTimeInstance(DateFormat.SHORT)
    val dateTimeFmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

    // 00:00:00.000 today is formatted as time-only
    assertEquals(timeFmt.format(Date(startOfToday)), formatter.format(startOfToday))
    // 23:59:59.999 yesterday is formatted with date+time
    assertEquals(dateTimeFmt.format(Date(oneMsBeforeMidnight)), formatter.format(oneMsBeforeMidnight))
    // Last year & epoch 0 reuse internal Date without corruption
    assertEquals(dateTimeFmt.format(Date(lastYear)), formatter.format(lastYear))
    assertEquals(dateTimeFmt.format(Date(0L)), formatter.format(0L))
    // Repeated call back to today still yields time-only
    assertEquals(timeFmt.format(Date(now)), formatter.format(now))
  }
}
