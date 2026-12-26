package com.babofon.app.feature.incall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telecom.TelecomManager
import com.babofon.app.core.common.goAsyncIO
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.calllog.CallLogRepository
import com.babofon.app.data.calllog.UnreadMissedCall
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import javax.inject.Inject

/**
 * Handles Telecom's missed-call notification broadcasts when Babofon is the default dialer.
 * Suppresses notifications for calls that were explicitly ignored via the Ignore action,
 * and validates normal missed calls against real unread CallLog entries.
 */
@AndroidEntryPoint
class MissedCallNotificationReceiver : BroadcastReceiver() {

  @Inject lateinit var callLogRepository: CallLogRepository
  @Inject lateinit var callNotificationManager: CallNotificationManager
  @Inject lateinit var ignoredCallTracker: IgnoredCallTracker
  @Inject lateinit var permissionsManager: PermissionsManager

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION) return

    val count = intent.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, 0)
    val extraPhoneNumber = intent.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER)

    goAsyncIO {
      if (!permissionsManager.isRoleHeld(PermissionsManager.ROLE_DIALER)) {
        return@goAsyncIO
      }

      if (count <= 0) {
        val remaining = callLogRepository.loadUnreadMissedCalls()
        val (_, regular) = partitionIgnored(remaining)
        if (regular.isEmpty()) {
          callNotificationManager.cancelMissedCallNotification()
        }
        return@goAsyncIO
      }

      val now = System.currentTimeMillis()
      val broadcastIsIgnored = ignoredCallTracker.isBroadcastForIgnoredCall(extraPhoneNumber, count, now)

      var unread = callLogRepository.loadUnreadMissedCalls()
      if (unread.isEmpty()) {
        delay(350L)
        unread = callLogRepository.loadUnreadMissedCalls()
      }

      val (ignoredEntries, regularEntries) = partitionIgnored(unread)
      if (ignoredEntries.isNotEmpty()) {
        val ignoredIds = ignoredEntries.map { it.id }
        callLogRepository.recordIgnoredCallEntries(ignoredIds)
        callLogRepository.markCallEntriesAsRead(ignoredIds)
        callNotificationManager.cancelSystemMissedCallsNotification()
      }

      val allIgnored = ArrayList(ignoredEntries)
      var remainingRegular = regularEntries
      if (broadcastIsIgnored && ignoredEntries.isEmpty()) {
        delay(500L)
        val retryUnread = callLogRepository.loadUnreadMissedCalls()
        val (retryIgnored, retryRegular) = partitionIgnored(retryUnread)
        if (retryIgnored.isNotEmpty()) {
          val retryIds = retryIgnored.map { it.id }
          callLogRepository.recordIgnoredCallEntries(retryIds)
          callLogRepository.markCallEntriesAsRead(retryIds)
          callNotificationManager.cancelSystemMissedCallsNotification()
          allIgnored.addAll(retryIgnored)
        }
        remainingRegular = retryRegular
      }

      if (remainingRegular.isEmpty()) {
        callNotificationManager.cancelMissedCallNotification()
        return@goAsyncIO
      }

      val evalNow = System.currentTimeMillis()
      val recentIgnored = ignoredCallTracker.latestRecentIgnoredRecord(evalNow)
      val shouldNotify = MissedCallNotificationPolicy.shouldPostMissedAlert(
        broadcastIsIgnored = broadcastIsIgnored,
        ignoredTimestampsMillis = allIgnored.map { it.timestampMillis },
        regularTimestampsMillis = remainingRegular.map { it.timestampMillis },
        latestRecentIgnoredStartedAtMillis = recentIgnored?.callStartedAtMillis,
        latestRecentIgnoredEventAtMillis = recentIgnored?.let { maxOf(it.endedAtMillis, it.ignoredAtMillis) },
        nowMillis = evalNow,
      )
      if (shouldNotify) {
        callNotificationManager.showMissedCallsNotification(remainingRegular)
      }
    }
  }

  private fun partitionIgnored(
    entries: List<UnreadMissedCall>,
  ): Pair<List<UnreadMissedCall>, List<UnreadMissedCall>> {
    val now = System.currentTimeMillis()
    val ignored = ArrayList<UnreadMissedCall>()
    val regular = ArrayList<UnreadMissedCall>()
    entries.forEach { entry ->
      if (
        ignoredCallTracker.isCallLogRowIgnored(
          rawNumber = entry.rawNumber,
          presentation = entry.presentation,
          callDateMillis = entry.timestampMillis,
          nowMillis = now,
        )
      ) {
        ignored.add(entry)
      } else {
        regular.add(entry)
      }
    }
    return ignored to regular
  }
}
