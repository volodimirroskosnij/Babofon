package com.babofon.app.feature.messages.receiver

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import com.babofon.app.core.common.goAsyncIO
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.feature.messages.notification.SmsNotificationManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class SmsDeliverReceiver : BroadcastReceiver() {

  @Inject lateinit var notificationManager: SmsNotificationManager
  @Inject lateinit var blocklistRepository: BlocklistRepository

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
    val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
    if (messages.isNullOrEmpty()) return

    val appContext = context.applicationContext
    val subId = listOf(
      intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_ID", SubscriptionManager.INVALID_SUBSCRIPTION_ID),
      intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.INVALID_SUBSCRIPTION_ID),
      intent.getIntExtra("subscription", SubscriptionManager.INVALID_SUBSCRIPTION_ID),
    ).firstOrNull { it >= 0 } ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID

    goAsyncIO {
      val grouped = messages.groupBy { it.originatingAddress.orEmpty().trim() }
      grouped.forEach { (address, parts) ->
        if (address.isEmpty()) return@forEach
        if (blocklistRepository.isBlockedAsync(address)) return@forEach

        val fullBody = parts.joinToString(separator = "") { it.messageBody.orEmpty() }
        if (parts.firstOrNull()?.messageClass == SmsMessage.MessageClass.CLASS_0) {
          if (fullBody.isNotBlank()) {
            notificationManager.showFlashSms(address, fullBody)
          }
          return@forEach
        }
        val now = System.currentTimeMillis()
        val sentTimestamp = parts.firstOrNull()?.timestampMillis ?: now
        val values = ContentValues().apply {
          put(Telephony.Sms.ADDRESS, address)
          put(Telephony.Sms.BODY, fullBody)
          put(Telephony.Sms.DATE, now)
          put(Telephony.Sms.DATE_SENT, sentTimestamp)
          put(Telephony.Sms.READ, 0)
          put(Telephony.Sms.SEEN, 0)
          if (subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subId)
        }

        val insertedUri = runCatching {
          appContext.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
        }.getOrNull() ?: return@forEach

        var threadId = -1L
        runCatching {
          appContext.contentResolver.query(
            insertedUri,
            arrayOf(Telephony.Sms.THREAD_ID),
            null,
            null,
            null,
          )?.use { cursor ->
            if (cursor.moveToFirst()) threadId = cursor.getLong(0)
          }
        }
        if (threadId <= 0L) {
          threadId = runCatching { Telephony.Threads.getOrCreateThreadId(appContext, address) }.getOrDefault(-1L)
        }

        notificationManager.showIncomingSms(
          threadId = threadId,
          address = address,
          body = fullBody,
          subId = subId,
        )
      }
    }
  }
}
