package com.babofon.app.feature.messages.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.babofon.app.core.common.SmsIntentParser
import com.babofon.app.data.sms.SmsSender
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

/**
 * Required by Android ROLE_SMS eligibility to respond via SMS from incoming call actions.
 */
@AndroidEntryPoint
class HeadlessSmsSendService : Service() {

  @Inject lateinit var smsSender: SmsSender

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
  private val activeTasks = AtomicInteger(0)
  @Volatile private var latestStartId: Int = 0

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    latestStartId = startId
    activeTasks.incrementAndGet()
    if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
      val parsed = SmsIntentParser.parse(intent)
      val recipients = parsed?.recipients.orEmpty()
      val body = parsed?.body.orEmpty()
      val subId = listOf(
        intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_ID", SubscriptionManager.INVALID_SUBSCRIPTION_ID),
        intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.INVALID_SUBSCRIPTION_ID),
        intent.getIntExtra("subscription", SubscriptionManager.INVALID_SUBSCRIPTION_ID),
      ).firstOrNull { it >= 0 }

      if (recipients.isNotEmpty() && body.isNotEmpty()) {
        scope.launch {
          try {
            recipients.forEach { recipient ->
              smsSender.sendSms(recipient, body, subId)
            }
          } finally {
            if (activeTasks.decrementAndGet() == 0) {
              stopSelf(latestStartId)
            }
          }
        }
        return START_NOT_STICKY
      }
    }
    if (activeTasks.decrementAndGet() == 0) {
      stopSelf(latestStartId)
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }
}
