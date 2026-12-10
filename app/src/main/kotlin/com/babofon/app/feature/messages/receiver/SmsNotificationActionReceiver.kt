package com.babofon.app.feature.messages.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.babofon.app.core.common.goAsyncIO
import com.babofon.app.data.sms.SmsRepository
import com.babofon.app.data.sms.SmsSendResult
import com.babofon.app.data.sms.SmsSender
import com.babofon.app.feature.messages.notification.SmsNotificationManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class SmsNotificationActionReceiver : BroadcastReceiver() {

  @Inject lateinit var smsRepository: SmsRepository
  @Inject lateinit var smsSender: SmsSender
  @Inject lateinit var notificationManager: SmsNotificationManager

  override fun onReceive(context: Context, intent: Intent) {
    val threadId = intent.getLongExtra(EXTRA_THREAD_ID, -1L)
    val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)

    when (intent.action) {
      ACTION_DISMISS -> {
        notificationManager.clearHistory(notifId)
      }

      ACTION_MARK_READ -> {
        goAsyncIO {
          if (threadId > 0L) smsRepository.markThreadRead(threadId)
          notificationManager.cancelById(notifId)
        }
      }

      ACTION_DIRECT_REPLY -> {
        val replyText = RemoteInput.getResultsFromIntent(intent)
          ?.getCharSequence(SmsNotificationManager.KEY_DIRECT_REPLY)
          ?.toString()
          ?.trim()
          .orEmpty()
        val address = intent.getStringExtra(EXTRA_ADDRESS).orEmpty()
        val subId = intent.getIntExtra(EXTRA_SUB_ID, -1)
        if (replyText.isEmpty() || address.isEmpty()) {
          notificationManager.cancelById(notifId)
          return
        }

        goAsyncIO {
          val res = smsSender.sendSms(address, replyText, subId.takeIf { it >= 0 })
          if (res is SmsSendResult.Sent) {
            if (threadId > 0L) smsRepository.markThreadRead(threadId)
            notificationManager.cancelById(notifId)
          }
        }
      }
    }
  }

  companion object {
    const val ACTION_MARK_READ = "com.babofon.app.SMS_MARK_READ"
    const val ACTION_DIRECT_REPLY = "com.babofon.app.SMS_DIRECT_REPLY"
    const val ACTION_DISMISS = "com.babofon.app.SMS_NOTIF_DISMISS"
    const val EXTRA_THREAD_ID = "extra_thread_id"
    const val EXTRA_ADDRESS = "extra_address"
    const val EXTRA_SUB_ID = "extra_sub_id"
    const val EXTRA_NOTIF_ID = "extra_notif_id"
  }
}
