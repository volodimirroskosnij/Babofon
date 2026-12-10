package com.babofon.app.feature.messages.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.babofon.app.feature.messages.notification.SmsNotificationManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Required by Android ROLE_SMS eligibility.
 * Surfaces a clear notification when an MMS arrives in SMS-only mode.
 */
@AndroidEntryPoint
class WapPushDeliverReceiver : BroadcastReceiver() {

  @Inject lateinit var notificationManager: SmsNotificationManager

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
    notificationManager.showUnsupportedMmsNotice()
  }
}
