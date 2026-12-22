package com.babofon.app.core.common

import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.database.Cursor
import android.database.CursorWrapper
import android.net.Uri
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

fun escapeSqlLike(value: String): String =
  value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

/**
 * Executes a paged [ContentResolver] query compatible across Android 8–16:
 * uses [Bundle] query arguments on API 30+ and `LIMIT/OFFSET` SQL sort clause on API 26–29,
 * falling back to manual cursor positioning if an OEM provider rejects `LIMIT` in `sortOrder`.
 */
fun ContentResolver.queryPagedCompat(
  uri: Uri,
  projection: Array<String>,
  selection: String?,
  selectionArgs: Array<String>?,
  sortOrder: String,
  limit: Int,
  offset: Int = 0,
): Cursor? {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    val bundle = Bundle().apply {
      putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
      if (offset > 0) {
        putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
      }
      putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
      if (selection != null) {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
      }
    }
    return query(uri, projection, bundle, null)
  }

  val limitedSort = if (offset > 0) {
    "$sortOrder LIMIT $limit OFFSET $offset"
  } else {
    "$sortOrder LIMIT $limit"
  }
  return try {
    query(uri, projection, selection, selectionArgs, limitedSort)
  } catch (_: RuntimeException) {
    query(uri, projection, selection, selectionArgs, sortOrder)?.let { cursor ->
      val safeOffset = offset.coerceAtLeast(0)
      val safeLimit = limit.coerceAtLeast(0)
      val cappedEnd = minOf(cursor.count, safeOffset + safeLimit)
      if (safeOffset > 0 && !cursor.moveToPosition(safeOffset - 1)) {
        cursor.moveToLast()
        cursor.moveToNext()
      }
      object : CursorWrapper(cursor) {
        override fun getCount(): Int = (cappedEnd - safeOffset).coerceAtLeast(0)
        override fun moveToNext(): Boolean {
          if (position + 1 >= cappedEnd) return false
          return super.moveToNext()
        }
      }
    }
  }
}

fun BroadcastReceiver.goAsyncIO(
  timeoutMs: Long = 8_000L,
  block: suspend () -> Unit,
) {
  val pendingResult = goAsync()
  val handler = CoroutineExceptionHandler { _, _ -> }
  CoroutineScope(SupervisorJob() + Dispatchers.IO + handler).launch {
    try {
      withTimeout(timeoutMs) { block() }
    } finally {
      pendingResult.finish()
    }
  }
}
