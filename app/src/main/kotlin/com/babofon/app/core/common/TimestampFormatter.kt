package com.babofon.app.core.common

import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * Formats timestamps for a cursor batch without re-allocating Calendar or DateFormat per row.
 */
class BatchTimestampFormatter(nowMillis: Long) {

  private val todayStartMillis: Long
  private val tomorrowStartMillis: Long
  private val timeFormat: DateFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
  private val dateTimeFormat: DateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

  init {
    val cal = Calendar.getInstance().apply {
      timeInMillis = nowMillis
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }
    todayStartMillis = cal.timeInMillis
    cal.add(Calendar.DAY_OF_YEAR, 1)
    tomorrowStartMillis = cal.timeInMillis
  }

  fun format(timestampMillis: Long): String {
    val date = Date(timestampMillis)
    return if (timestampMillis in todayStartMillis until tomorrowStartMillis) {
      timeFormat.format(date)
    } else {
      dateTimeFormat.format(date)
    }
  }
}
