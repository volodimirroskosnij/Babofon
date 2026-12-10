package com.babofon.app.feature.messages.receiver

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import com.babofon.app.core.common.goAsyncIO
import com.babofon.app.data.sms.SmsSender
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class SmsStatusReceiver : BroadcastReceiver() {

  @Inject lateinit var smsSender: SmsSender

  override fun onReceive(context: Context, intent: Intent) {
    val action = intent.action ?: return
    if (action != ACTION_SMS_SENT && action != ACTION_SMS_DELIVERED) return

    val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
    val totalParts = intent.getIntExtra(EXTRA_TOTAL_PARTS, 1)
    val partIndex = intent.getIntExtra(EXTRA_PART_INDEX, 0)
    if (messageId <= 0L) return

    val result = resultCode
    val pdu = if (action == ACTION_SMS_DELIVERED) intent.getByteArrayExtra("pdu") else null
    val format = if (action == ACTION_SMS_DELIVERED) intent.getStringExtra("format") else null

    goAsyncIO {
      when (action) {
        ACTION_SMS_SENT -> smsSender.onSentResult(messageId, totalParts, partIndex, result)
        ACTION_SMS_DELIVERED -> {
          val status = resolveDeliveryStatus(pdu, format, result)
          smsSender.onDeliveryResult(messageId, totalParts, partIndex, status)
        }
      }
    }
  }

  private fun resolveDeliveryStatus(pdu: ByteArray?, format: String?, resultCode: Int): Int {
    val parsedStatus = pdu?.let {
      runCatching { SmsMessage.createFromPdu(it, format)?.status }.getOrNull()
    }
    if (parsedStatus != null) {
      return when {
        parsedStatus == Telephony.Sms.STATUS_COMPLETE -> Telephony.Sms.STATUS_COMPLETE
        parsedStatus >= Telephony.Sms.STATUS_FAILED -> Telephony.Sms.STATUS_FAILED
        else -> Telephony.Sms.STATUS_PENDING
      }
    }
    return if (resultCode == Activity.RESULT_OK) {
      Telephony.Sms.STATUS_COMPLETE
    } else {
      Telephony.Sms.STATUS_FAILED
    }
  }

  companion object {
    const val ACTION_SMS_SENT = "com.babofon.app.SMS_SENT"
    const val ACTION_SMS_DELIVERED = "com.babofon.app.SMS_DELIVERED"
    const val EXTRA_MESSAGE_ID = "extra_sms_message_id"
    const val EXTRA_TOTAL_PARTS = "extra_sms_total_parts"
    const val EXTRA_PART_INDEX = "extra_sms_part_index"
  }
}
