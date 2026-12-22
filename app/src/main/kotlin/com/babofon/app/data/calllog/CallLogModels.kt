package com.babofon.app.data.calllog

import androidx.compose.runtime.Immutable
import com.babofon.app.core.model.CallDirection

enum class CallLogFilter {
  ALL,
  MISSED,
  INCOMING,
  OUTGOING,
}

@Immutable
data class CallLogItemUi(
  val id: Long,
  val contactId: Long?,
  val displayName: String,
  val rawNumber: String,
  val formattedNumber: String,
  val comparisonKey: String = "",
  val e164Number: String = "",
  val photoUri: String?,
  val direction: CallDirection,
  val timestampMillis: Long,
  val timestampLabel: String,
  val durationSeconds: Long,
  val simSlot: Int?,
  val isDialable: Boolean,
)

@Immutable
data class UnreadMissedCall(
  val id: Long,
  val rawNumber: String,
  val presentation: Int,
  val displayName: String,
  val timestampMillis: Long,
)
