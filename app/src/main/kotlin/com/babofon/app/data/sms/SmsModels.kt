package com.babofon.app.data.sms

import android.provider.Telephony
import androidx.compose.runtime.Immutable

enum class SmsDeliveryStatus {
  INCOMING,
  SENDING,
  SENT,
  DELIVERED,
  FAILED,
}

object SmsStatusMapper {
  fun mapDeliveryStatus(type: Int, status: Int): SmsDeliveryStatus = when (type) {
    Telephony.Sms.MESSAGE_TYPE_INBOX -> SmsDeliveryStatus.INCOMING
    Telephony.Sms.MESSAGE_TYPE_FAILED -> SmsDeliveryStatus.FAILED
    Telephony.Sms.MESSAGE_TYPE_OUTBOX, Telephony.Sms.MESSAGE_TYPE_QUEUED, Telephony.Sms.MESSAGE_TYPE_DRAFT ->
      SmsDeliveryStatus.SENDING
    Telephony.Sms.MESSAGE_TYPE_SENT -> when (status) {
      Telephony.Sms.STATUS_COMPLETE -> SmsDeliveryStatus.DELIVERED
      Telephony.Sms.STATUS_FAILED -> SmsDeliveryStatus.FAILED
      else -> SmsDeliveryStatus.SENT
    }
    else -> SmsDeliveryStatus.SENT
  }
}

@Immutable
data class SmsThreadItemUi(
  val threadId: Long,
  val address: String,
  val comparisonKey: String = "",
  val e164Address: String = "",
  val displayName: String,
  val photoUri: String?,
  val contactId: Long?,
  val snippet: String,
  val timestampMillis: Long,
  val timestampLabel: String,
  val unreadCount: Int,
  val simSlot: Int?,
  val isPinned: Boolean,
  val isArchived: Boolean,
  val isReadOnly: Boolean,
)

@Immutable
data class SmsMessageUi(
  val id: Long,
  val threadId: Long,
  val address: String,
  val body: String,
  val timestampMillis: Long,
  val timestampLabel: String,
  val isIncoming: Boolean,
  val status: SmsDeliveryStatus,
  val simSlot: Int?,
)

@Immutable
data class SmsLengthInfo(
  val segments: Int,
  val usedInCurrentSegment: Int,
  val remainingInCurrentSegment: Int,
  val isUnicode: Boolean,
  val segmentCapacity: Int = if (isUnicode) 70 else 160,
)

object SmsSenderClassifier {
  fun isReadOnlySender(address: String): Boolean {
    val trimmed = address.trim()
    if (trimmed.isEmpty()) return true
    return trimmed.any { it.isLetter() }
  }
}
