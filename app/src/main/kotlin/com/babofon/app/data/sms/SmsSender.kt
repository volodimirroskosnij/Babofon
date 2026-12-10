package com.babofon.app.data.sms

import android.app.Activity
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SmsMessage
import com.babofon.app.data.local.SmsSendProgressDao
import com.babofon.app.data.local.SmsSendProgressEntity
import com.babofon.app.feature.messages.receiver.SmsStatusReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SmsSendResult {
  data class Sent(val messageId: Long) : SmsSendResult
  object DefaultRoleRequired : SmsSendResult
  object Failed : SmsSendResult
}

@Singleton
class SmsSender @Inject constructor(
  @ApplicationContext private val context: Context,
  private val smsSendProgressDao: SmsSendProgressDao,
) {
  private val progressMutex = Mutex()

  private fun isDefaultSmsApp(): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val roleManager = context.getSystemService(RoleManager::class.java)
      if (roleManager != null && roleManager.isRoleHeld(RoleManager.ROLE_SMS)) {
        return true
      }
    }
    return runCatching {
      Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
    }.getOrDefault(false)
  }

  fun calculateLength(text: String): SmsLengthInfo {
    if (text.isEmpty()) {
      return SmsLengthInfo(
        segments = 0,
        usedInCurrentSegment = 0,
        remainingInCurrentSegment = 160,
        isUnicode = false,
        segmentCapacity = 160,
      )
    }
    val params = SmsMessage.calculateLength(text, false)
    val segments = params[0].coerceAtLeast(1)
    val remaining = params[2]
    val isUnicode = params[3] == SmsMessage.ENCODING_16BIT
    val perSeg = if (segments <= 1) {
      if (isUnicode) 70 else 160
    } else {
      if (isUnicode) 67 else 153
    }
    val clampedRemaining = remaining.coerceIn(0, perSeg)
    val usedInCurrent = (perSeg - clampedRemaining).coerceIn(0, perSeg)
    return SmsLengthInfo(
      segments = segments,
      usedInCurrentSegment = usedInCurrent,
      remainingInCurrentSegment = clampedRemaining,
      isUnicode = isUnicode,
      segmentCapacity = perSeg,
    )
  }

  suspend fun sendSms(address: String, body: String, subscriptionId: Int?): SmsSendResult =
    withContext(Dispatchers.IO) {
      val cleanAddress = address.trim()
      val cleanBody = body.trim()
      if (cleanAddress.isEmpty() || cleanBody.isEmpty()) return@withContext SmsSendResult.Failed
      if (!isDefaultSmsApp()) return@withContext SmsSendResult.DefaultRoleRequired

      val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val baseSmsManager = context.getSystemService(SmsManager::class.java)
          ?: return@withContext SmsSendResult.Failed
        if (subscriptionId != null && subscriptionId >= 0) {
          baseSmsManager.createForSubscriptionId(subscriptionId)
        } else {
          baseSmsManager
        }
      } else {
        @Suppress("DEPRECATION")
        if (subscriptionId != null && subscriptionId >= 0) {
          SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        } else {
          SmsManager.getDefault()
        }
      }

      val now = System.currentTimeMillis()
      val values = ContentValues().apply {
        put(Telephony.Sms.ADDRESS, cleanAddress)
        put(Telephony.Sms.BODY, cleanBody)
        put(Telephony.Sms.DATE, now)
        put(Telephony.Sms.READ, 1)
        put(Telephony.Sms.SEEN, 1)
        put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_NONE)
        if (subscriptionId != null && subscriptionId >= 0) {
          put(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
        }
      }

      val insertedUri = runCatching {
        context.contentResolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values)
      }.getOrNull() ?: return@withContext SmsSendResult.Failed

      val messageId = runCatching { ContentUris.parseId(insertedUri) }.getOrNull()
        ?.takeIf { it > 0L } ?: return@withContext SmsSendResult.Failed

      val parts = smsManager.divideMessage(cleanBody)
      if (parts.isEmpty()) {
        markMessageFailed(messageId)
        return@withContext SmsSendResult.Failed
      }

      progressMutex.withLock {
        smsSendProgressDao.deleteOlderThan(now - 7L * 24L * 60L * 60L * 1000L)
        smsSendProgressDao.upsert(
          SmsSendProgressEntity(
            messageId = messageId,
            totalParts = parts.size,
            createdAtMillis = now,
          ),
        )
      }

      val sentIntents = ArrayList<PendingIntent>(parts.size)
      val deliveryIntents = ArrayList<PendingIntent>(parts.size)
      val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
      val baseCode = (messageId.toInt() and 0x7FFF) shl 8
      for (index in parts.indices) {
        val partCode = index and 0xFF
        val sentIntent = Intent(context, SmsStatusReceiver::class.java).apply {
          action = SmsStatusReceiver.ACTION_SMS_SENT
          data = Uri.parse("babofon://sms-sent/$messageId/$index")
          putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
          putExtra(SmsStatusReceiver.EXTRA_TOTAL_PARTS, parts.size)
          putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, index)
        }
        sentIntents.add(
          PendingIntent.getBroadcast(
            context,
            baseCode or partCode,
            sentIntent,
            PendingIntent.FLAG_ONE_SHOT or mutableFlag,
          ),
        )

        val deliveryIntent = Intent(context, SmsStatusReceiver::class.java).apply {
          action = SmsStatusReceiver.ACTION_SMS_DELIVERED
          data = Uri.parse("babofon://sms-delivered/$messageId/$index")
          putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
          putExtra(SmsStatusReceiver.EXTRA_TOTAL_PARTS, parts.size)
          putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, index)
        }
        deliveryIntents.add(
          PendingIntent.getBroadcast(
            context,
            0x0100_0000 or baseCode or partCode,
            deliveryIntent,
            PendingIntent.FLAG_ONE_SHOT or mutableFlag,
          ),
        )
      }

      val sendResult = runCatching {
        smsManager.sendMultipartTextMessage(cleanAddress, null, parts, sentIntents, deliveryIntents)
      }
      if (sendResult.isFailure) {
        progressMutex.withLock {
          smsSendProgressDao.deleteByMessageId(messageId)
        }
        markMessageFailed(messageId)
        return@withContext SmsSendResult.Failed
      }

      SmsSendResult.Sent(messageId)
    }

  suspend fun retrySms(messageId: Long, address: String, body: String, subscriptionId: Int?): SmsSendResult {
    val result = sendSms(address, body, subscriptionId)
    if (result is SmsSendResult.Sent && messageId > 0L) {
      withContext(Dispatchers.IO) {
        progressMutex.withLock {
          smsSendProgressDao.deleteByMessageId(messageId)
        }
        runCatching {
          val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
          context.contentResolver.delete(uri, null, null)
        }
      }
    }
    return result
  }

  suspend fun onSentResult(messageId: Long, totalParts: Int, partIndex: Int, resultCode: Int) =
    withContext(Dispatchers.IO) {
      if (messageId <= 0L) return@withContext
      progressMutex.withLock {
        val existing = smsSendProgressDao.getByMessageId(messageId)
          ?: SmsSendProgressEntity(
            messageId = messageId,
            totalParts = totalParts.coerceAtLeast(1),
            createdAtMillis = System.currentTimeMillis(),
          )
        if (existing.hasFailed) return@withLock

        if (resultCode != Activity.RESULT_OK) {
          smsSendProgressDao.upsert(existing.copy(hasFailed = true))
          markMessageFailed(messageId)
          return@withLock
        }

        val sentSet = parsePartSet(existing.sentPartsCsv)
        sentSet.add(partIndex)
        val deliveredSet = parsePartSet(existing.deliveredPartsCsv)
        val allSent = sentSet.size >= existing.totalParts.coerceAtLeast(1)
        val allDelivered = deliveredSet.size >= existing.totalParts.coerceAtLeast(1)

        if (allSent) {
          val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
          val values = ContentValues().apply {
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
            put(
              Telephony.Sms.STATUS,
              if (allDelivered) Telephony.Sms.STATUS_COMPLETE else Telephony.Sms.STATUS_NONE,
            )
          }
          runCatching { context.contentResolver.update(uri, values, null, null) }
        }

        if (allSent && allDelivered) {
          smsSendProgressDao.deleteByMessageId(messageId)
        } else {
          smsSendProgressDao.upsert(existing.copy(sentPartsCsv = encodePartSet(sentSet)))
        }
      }
    }

  suspend fun onDeliveryResult(messageId: Long, totalParts: Int, partIndex: Int, smsStatus: Int) =
    withContext(Dispatchers.IO) {
      if (messageId <= 0L) return@withContext
      if (smsStatus == Telephony.Sms.STATUS_PENDING) return@withContext

      progressMutex.withLock {
        val existing = smsSendProgressDao.getByMessageId(messageId)
          ?: SmsSendProgressEntity(
            messageId = messageId,
            totalParts = totalParts.coerceAtLeast(1),
            createdAtMillis = System.currentTimeMillis(),
          )
        if (existing.hasFailed) return@withLock

        if (smsStatus >= Telephony.Sms.STATUS_FAILED) {
          smsSendProgressDao.upsert(existing.copy(hasFailed = true))
          val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
          val values = ContentValues().apply {
            put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED)
          }
          runCatching { context.contentResolver.update(uri, values, null, null) }
          return@withLock
        }

        if (smsStatus == Telephony.Sms.STATUS_COMPLETE) {
          val deliveredSet = parsePartSet(existing.deliveredPartsCsv)
          deliveredSet.add(partIndex)
          val sentSet = parsePartSet(existing.sentPartsCsv)
          val allDelivered = deliveredSet.size >= existing.totalParts.coerceAtLeast(1)
          val allSent = sentSet.size >= existing.totalParts.coerceAtLeast(1)

          if (allDelivered) {
            val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
            val values = ContentValues().apply {
              put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE)
              if (allSent) {
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
              }
            }
            runCatching { context.contentResolver.update(uri, values, null, null) }
          }

          if (allSent && allDelivered) {
            smsSendProgressDao.deleteByMessageId(messageId)
          } else {
            smsSendProgressDao.upsert(existing.copy(deliveredPartsCsv = encodePartSet(deliveredSet)))
          }
        }
      }
    }

  private fun parsePartSet(csv: String): MutableSet<Int> {
    if (csv.isBlank()) return HashSet()
    return csv.split(',').mapNotNullTo(HashSet()) { it.toIntOrNull() }
  }

  private fun encodePartSet(parts: Set<Int>): String = parts.sorted().joinToString(",")

  private fun markMessageFailed(messageId: Long) {
    val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
    val values = ContentValues().apply {
      put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED)
      put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED)
    }
    runCatching { context.contentResolver.update(uri, values, null, null) }
  }
}
