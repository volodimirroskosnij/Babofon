package com.babofon.app.feature.messages.notification

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.babofon.app.NotificationTrampolineActivity
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.data.sms.SmsSenderClassifier
import com.babofon.app.feature.messages.receiver.SmsNotificationActionReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.LinkedHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SmsNotificationManager @Inject constructor(
  @ApplicationContext private val context: Context,
  private val contactsRepository: ContactsRepository,
) {
  companion object {
    const val CHANNEL_SMS = "sms_incoming_v1"
    const val EXTRA_OPEN_THREAD_ID = "extra_open_sms_thread_id"
    const val EXTRA_OPEN_ADDRESS = "extra_open_sms_address"
    const val EXTRA_OPEN_MESSAGES_TAB = "extra_open_messages_tab"
    const val KEY_DIRECT_REPLY = "key_sms_direct_reply"
    private const val GROUP_SMS = "babofon_sms_incoming_group"
    private const val GROUP_SUMMARY_ID = 4998
    private const val MMS_NOTICE_ID = 4999
    private const val MAX_ACTIVE_SMS_NOTIFS = 28
    private const val MAX_TRACKED_THREADS = 50
    private const val MAX_HISTORY_PER_THREAD = 6
    private const val ALERT_BURST_WINDOW_MS = 4_000L
    private const val THREAD_ALERT_COOLDOWN_MS = 3_000L
    private const val MAX_LOUD_ALERTS_IN_WINDOW = 2
    private const val SUMMARY_UPDATE_MIN_INTERVAL_MS = 3_000L
  }

  private val manager: NotificationManager?
    get() = context.getSystemService(NotificationManager::class.java)

  private fun resCtx(): Context = AppLocaleManager.localizedContext(context)

  @Volatile
  private var activeThreadId: Long = -1L
  @Volatile
  private var activeAddressKey: String = ""

  private val historyLock = Any()
  private val messageHistory = object : LinkedHashMap<Int, MutableList<Pair<Long, String>>>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, MutableList<Pair<Long, String>>>?): Boolean =
      size > MAX_TRACKED_THREADS
  }

  private val burstLock = Any()
  private val notifyLock = Any()
  private val recentAlertMillis = ArrayDeque<Long>()
  private var lastSummaryPostedMillis: Long = 0L
  private val lastAlertByNotif = object : LinkedHashMap<Int, Long>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Long>?): Boolean =
      size > MAX_TRACKED_THREADS
  }

  fun setThreadActive(threadId: Long, address: String = "", active: Boolean) {
    val key = normalizeAddressKey(address)
    if (active) {
      activeThreadId = if (threadId > 0L) threadId else -1L
      activeAddressKey = key
    } else {
      if (threadId > 0L && activeThreadId == threadId) {
        activeThreadId = -1L
        if (key.isEmpty() || activeAddressKey == key) {
          activeAddressKey = ""
        }
      } else if (threadId <= 0L && key.isNotEmpty() && activeAddressKey == key) {
        activeAddressKey = ""
      }
    }
  }

  private fun normalizeAddressKey(address: String): String {
    val trimmed = address.trim()
    if (trimmed.isEmpty()) return ""
    val digits = trimmed.filter { it.isDigit() }
    return if (digits.length >= 9) digits.takeLast(9) else trimmed.lowercase()
  }

  fun ensureChannel() {
    val nm = manager ?: return
    val channel = NotificationChannel(
      CHANNEL_SMS,
      resCtx().getString(R.string.notif_channel_sms),
      NotificationManager.IMPORTANCE_HIGH,
    )
    nm.createNotificationChannel(channel)
  }

  @SuppressLint("MissingPermission")
  suspend fun showIncomingSms(threadId: Long, address: String, body: String, subId: Int) {
    val incomingKey = normalizeAddressKey(address)
    if (threadId > 0L && threadId == activeThreadId) return
    if (incomingKey.isNotEmpty() && incomingKey == activeAddressKey) return
    ensureChannel()
    val nm = manager ?: return
    val loc = resCtx()

    val contact = if (!SmsSenderClassifier.isReadOnlySender(address)) {
      contactsRepository.findContactByPhoneWithFallback(address)
    } else {
      null
    }
    val title = contact?.displayName ?: address
    val notifId = notificationIdFor(threadId, address)
    val now = System.currentTimeMillis()
    val recentMessages = synchronized(historyLock) {
      val list = messageHistory.getOrPut(notifId) { mutableListOf() }
      list.add(now to body)
      if (list.size > MAX_HISTORY_PER_THREAD) list.removeAt(0)
      list.toList()
    }
    val silentInBurst = shouldSilenceBurst(notifId, now)
    val senderPerson = Person.Builder().setName(title).build()
    val messagingStyle = NotificationCompat.MessagingStyle(senderPerson)
    recentMessages.forEach { (ts, text) ->
      messagingStyle.addMessage(text, ts, senderPerson)
    }

    val openIntent = NotificationTrampolineActivity.createIntent(context).apply {
      putExtra(EXTRA_OPEN_THREAD_ID, threadId)
      putExtra(EXTRA_OPEN_ADDRESS, address)
    }
    val openPending = PendingIntent.getActivity(
      context,
      notifId,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val markReadIntent = Intent(context, SmsNotificationActionReceiver::class.java).apply {
      action = SmsNotificationActionReceiver.ACTION_MARK_READ
      putExtra(SmsNotificationActionReceiver.EXTRA_THREAD_ID, threadId)
      putExtra(SmsNotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
    }
    val markReadPending = PendingIntent.getBroadcast(
      context,
      notifId + 300_000,
      markReadIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val dismissIntent = Intent(context, SmsNotificationActionReceiver::class.java).apply {
      action = SmsNotificationActionReceiver.ACTION_DISMISS
      putExtra(SmsNotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
    }
    val dismissPending = PendingIntent.getBroadcast(
      context,
      notifId + 900_000,
      dismissIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val markReadAction = NotificationCompat.Action.Builder(
      0,
      loc.getString(R.string.sms_mark_read),
      markReadPending,
    )
      .setAuthenticationRequired(true)
      .build()

    val builder = NotificationCompat.Builder(context, CHANNEL_SMS)
      .setSmallIcon(R.drawable.ic_notif_sms)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(messagingStyle)
      .setCategory(NotificationCompat.CATEGORY_MESSAGE)
      .setPriority(if (silentInBurst) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
      .setSilent(silentInBurst)
      .setGroup(GROUP_SMS)
      .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
      .setAutoCancel(true)
      .setContentIntent(openPending)
      .setDeleteIntent(dismissPending)
      .addAction(markReadAction)

    if (!SmsSenderClassifier.isReadOnlySender(address)) {
      val remoteInput = RemoteInput.Builder(KEY_DIRECT_REPLY)
        .setLabel(loc.getString(R.string.sms_reply))
        .build()
      val replyIntent = Intent(context, SmsNotificationActionReceiver::class.java).apply {
        action = SmsNotificationActionReceiver.ACTION_DIRECT_REPLY
        putExtra(SmsNotificationActionReceiver.EXTRA_THREAD_ID, threadId)
        putExtra(SmsNotificationActionReceiver.EXTRA_ADDRESS, address)
        putExtra(SmsNotificationActionReceiver.EXTRA_SUB_ID, subId)
        putExtra(SmsNotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
      }
      val replyMutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        PendingIntent.FLAG_MUTABLE
      } else {
        0
      }
      val replyPending = PendingIntent.getBroadcast(
        context,
        notifId + 600_000,
        replyIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or replyMutableFlag,
      )
      val replyAction = NotificationCompat.Action.Builder(
        0,
        loc.getString(R.string.sms_reply),
        replyPending,
      )
        .addRemoteInput(remoteInput)
        .setAuthenticationRequired(true)
        .build()
      builder.addAction(replyAction)
    }

    synchronized(notifyLock) {
      evictOldSmsNotificationsIfNeeded(nm, notifId)
      nm.notify(notifId, builder.build())
      postSummaryNotificationIfDue(nm, now)
    }
  }

  private fun evictOldSmsNotificationsIfNeeded(nm: NotificationManager, incomingNotifId: Int) {
    val activeChildren = runCatching {
      nm.activeNotifications
        .filter { it.id != GROUP_SUMMARY_ID && it.notification.group == GROUP_SMS }
        .sortedBy { it.postTime }
    }.getOrDefault(emptyList())
    if (activeChildren.any { it.id == incomingNotifId } || activeChildren.size < MAX_ACTIVE_SMS_NOTIFS) {
      return
    }
    val toRemove = activeChildren.size - MAX_ACTIVE_SMS_NOTIFS + 1
    activeChildren.take(toRemove).forEach { old ->
      synchronized(historyLock) { messageHistory.remove(old.id) }
      nm.cancel(old.id)
    }
  }

  @SuppressLint("MissingPermission")
  private fun postSummaryNotificationIfDue(nm: NotificationManager, now: Long) {
    val hasSummary = runCatching {
      nm.activeNotifications.any { it.id == GROUP_SUMMARY_ID }
    }.getOrDefault(false)
    val shouldPost = synchronized(burstLock) {
      if (!hasSummary || (now - lastSummaryPostedMillis) >= SUMMARY_UPDATE_MIN_INTERVAL_MS) {
        lastSummaryPostedMillis = now
        true
      } else {
        false
      }
    }
    if (!shouldPost) return
    val openMessagesIntent = NotificationTrampolineActivity.createIntent(context).apply {
      putExtra(EXTRA_OPEN_MESSAGES_TAB, true)
    }
    val summaryPending = PendingIntent.getActivity(
      context,
      GROUP_SUMMARY_ID,
      openMessagesIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val summary = NotificationCompat.Builder(context, CHANNEL_SMS)
      .setSmallIcon(R.drawable.ic_notif_sms)
      .setContentTitle(resCtx().getString(R.string.nav_messages))
      .setGroup(GROUP_SMS)
      .setGroupSummary(true)
      .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
      .setSilent(true)
      .setAutoCancel(true)
      .setContentIntent(summaryPending)
      .build()
    nm.notify(GROUP_SUMMARY_ID, summary)
  }

  private fun shouldSilenceBurst(notifId: Int, now: Long): Boolean {
    synchronized(burstLock) {
      while (recentAlertMillis.isNotEmpty() && now - recentAlertMillis.first() > ALERT_BURST_WINDOW_MS) {
        recentAlertMillis.removeFirst()
      }
      val lastForThread = lastAlertByNotif[notifId] ?: 0L
      if ((now - lastForThread) < THREAD_ALERT_COOLDOWN_MS || recentAlertMillis.size >= MAX_LOUD_ALERTS_IN_WINDOW) {
        return true
      }
      recentAlertMillis.addLast(now)
      lastAlertByNotif[notifId] = now
      return false
    }
  }

  @SuppressLint("MissingPermission")
  fun showUnsupportedMmsNotice() {
    ensureChannel()
    val nm = manager ?: return
    val openMessagesIntent = NotificationTrampolineActivity.createIntent(context).apply {
      putExtra(EXTRA_OPEN_MESSAGES_TAB, true)
    }
    val openPending = PendingIntent.getActivity(
      context,
      MMS_NOTICE_ID,
      openMessagesIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val loc = resCtx()
    val notification = NotificationCompat.Builder(context, CHANNEL_SMS)
      .setSmallIcon(R.drawable.ic_notif_sms)
      .setContentTitle(loc.getString(R.string.sms_mms_unsupported_title))
      .setContentText(loc.getString(R.string.sms_mms_unsupported_body))
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .setAutoCancel(true)
      .setContentIntent(openPending)
      .build()
    nm.notify(MMS_NOTICE_ID, notification)
  }

  @SuppressLint("MissingPermission")
  suspend fun showFlashSms(address: String, body: String) {
    ensureChannel()
    val nm = manager ?: return
    val loc = resCtx()
    val contact = if (!SmsSenderClassifier.isReadOnlySender(address)) {
      contactsRepository.findContactByPhoneWithFallback(address)
    } else {
      null
    }
    val senderLabel = contact?.displayName ?: address
    val notifId = 500_000 + ((address.hashCode() xor body.hashCode()) and 0x7FFF)
    val openIntent = NotificationTrampolineActivity.createIntent(context).apply {
      putExtra(EXTRA_OPEN_MESSAGES_TAB, true)
    }
    val openPending = PendingIntent.getActivity(
      context,
      notifId,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val notification = NotificationCompat.Builder(context, CHANNEL_SMS)
      .setSmallIcon(R.drawable.ic_notif_sms)
      .setContentTitle(loc.getString(R.string.sms_flash_title, senderLabel))
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setCategory(NotificationCompat.CATEGORY_MESSAGE)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setAutoCancel(true)
      .setContentIntent(openPending)
      .build()
    nm.notify(notifId, notification)
  }

  fun clearHistory(notifId: Int) {
    if (notifId > 0) {
      synchronized(historyLock) { messageHistory.remove(notifId) }
    }
  }

  fun cancelById(notifId: Int) {
    if (notifId > 0) {
      synchronized(historyLock) { messageHistory.remove(notifId) }
      manager?.let { nm ->
        nm.cancel(notifId)
        cancelSummaryIfEmpty(nm)
      }
    }
  }

  fun cancelForThread(threadId: Long, address: String = "") {
    val nm = manager
    if (threadId > 0L) {
      val id = notificationIdFor(threadId, address)
      synchronized(historyLock) { messageHistory.remove(id) }
      nm?.cancel(id)
    }
    if (address.isNotBlank()) {
      val fallbackId = notificationIdFor(-1L, address)
      synchronized(historyLock) { messageHistory.remove(fallbackId) }
      nm?.cancel(fallbackId)
    }
    if (nm != null) {
      cancelSummaryIfEmpty(nm)
    }
  }

  private fun cancelSummaryIfEmpty(nm: NotificationManager) {
    val hasChildren = runCatching {
      nm.activeNotifications.any { it.id != GROUP_SUMMARY_ID && it.notification.group == GROUP_SMS }
    }.getOrDefault(false)
    if (!hasChildren) {
      synchronized(burstLock) { lastSummaryPostedMillis = 0L }
      nm.cancel(GROUP_SUMMARY_ID)
    }
  }

  private fun notificationIdFor(threadId: Long, address: String): Int =
    if (threadId > 0L) {
      10_000 + (threadId % 100_000L).toInt()
    } else {
      200_000 + (address.hashCode() and 0x7FFF)
    }
}
