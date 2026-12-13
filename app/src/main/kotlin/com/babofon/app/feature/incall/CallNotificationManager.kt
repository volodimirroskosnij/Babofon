package com.babofon.app.feature.incall

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import com.babofon.app.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CallNotificationManager @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  companion object {
    const val CHANNEL_INCOMING = "calls_incoming_v1"
    const val CHANNEL_ONGOING = "calls_ongoing_v1"
    const val INCOMING_NOTIFICATION_ID = 4001
    const val ONGOING_NOTIFICATION_ID = 4002
  }

  private val manager: NotificationManager?
    get() = context.getSystemService(NotificationManager::class.java)

  fun ensureChannels() {
    val nm = manager ?: return
    val incoming = NotificationChannel(
      CHANNEL_INCOMING,
      context.getString(R.string.notif_channel_incoming),
      NotificationManager.IMPORTANCE_HIGH,
    ).apply {
      setSound(null, null)
      enableVibration(false)
      lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    }
    val ongoing = NotificationChannel(
      CHANNEL_ONGOING,
      context.getString(R.string.notif_channel_ongoing),
      NotificationManager.IMPORTANCE_LOW,
    ).apply {
      setSound(null, null)
      enableVibration(false)
      lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    }
    nm.createNotificationChannel(incoming)
    nm.createNotificationChannel(ongoing)
  }

  @SuppressLint("MissingPermission")
  fun showIncomingCallNotification(call: ActiveCallUi) {
    ensureChannels()
    val nm = manager ?: return

    val fullScreenPending = fullScreenInCallPendingIntent()
    val answerPending = actionPendingIntent(CallActionReceiver.ACTION_ANSWER, 101, call.callId)
    val declinePending = actionPendingIntent(CallActionReceiver.ACTION_DECLINE, 102, call.callId)
    val ignorePending = actionPendingIntent(CallActionReceiver.ACTION_IGNORE, 103, call.callId)
    val callerName = call.displayName.ifBlank { context.getString(R.string.call_unknown_number) }
    val caller = Person.Builder().setName(callerName).build()

    val notification = NotificationCompat.Builder(context, CHANNEL_INCOMING)
      .setSmallIcon(R.drawable.ic_notif_call)
      .setContentTitle(callerName)
      .setContentText(context.getString(R.string.notif_incoming_call))
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setAutoCancel(false)
      .addPerson(caller)
      .setContentIntent(fullScreenPending)
      .setFullScreenIntent(fullScreenPending, true)
      .addAction(
        R.drawable.ic_call_end,
        context.getString(R.string.call_action_decline),
        declinePending,
      )
      .addAction(
        R.drawable.ic_notifications_off,
        context.getString(R.string.call_action_ignore),
        ignorePending,
      )
      .addAction(
        R.drawable.ic_call,
        context.getString(R.string.call_action_answer),
        answerPending,
      )
      .build()

    nm.notify(INCOMING_NOTIFICATION_ID, notification)
  }

  fun cancelIncomingNotification() {
    manager?.cancel(INCOMING_NOTIFICATION_ID)
  }

  fun buildOngoingCallNotification(call: ActiveCallUi, isMuted: Boolean): Notification {
    ensureChannels()
    val contentPending = fullScreenInCallPendingIntent()
    val hangupPending = actionPendingIntent(CallActionReceiver.ACTION_HANGUP, 201, call.callId)
    val mutePending = actionPendingIntent(CallActionReceiver.ACTION_TOGGLE_MUTE, 202, call.callId)

    val statusText = when (call.status) {
      CallStatus.HOLDING -> context.getString(R.string.call_status_holding)
      CallStatus.DIALING, CallStatus.CONNECTING -> context.getString(R.string.call_status_dialing)
      else -> context.getString(R.string.notif_ongoing_call)
    }

    val muteLabel = context.getString(
      if (isMuted) R.string.call_action_unmute else R.string.call_action_mute,
    )
    val callerName = call.displayName.ifBlank { context.getString(R.string.call_unknown_number) }
    val caller = Person.Builder().setName(callerName).build()
    val builder = NotificationCompat.Builder(context, CHANNEL_ONGOING)
      .setSmallIcon(R.drawable.ic_notif_call)
      .setContentTitle(callerName)
      .setContentText(statusText)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(contentPending)
      .setStyle(NotificationCompat.CallStyle.forOngoingCall(caller, hangupPending))
      .addAction(0, muteLabel, mutePending)

    if (call.status == CallStatus.ACTIVE && call.connectTimeMillis > 0L) {
      builder.setWhen(call.connectTimeMillis)
      builder.setUsesChronometer(true)
    }
    return builder.build()
  }

  private fun fullScreenInCallPendingIntent(): PendingIntent {
    val intent = Intent(context, InCallActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    return PendingIntent.getActivity(
      context,
      100,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun actionPendingIntent(action: String, requestCode: Int, callId: Int = -1): PendingIntent {
    val intent = Intent(context, CallActionReceiver::class.java).apply {
      this.action = action
      if (callId > 0) {
        putExtra(CallActionReceiver.EXTRA_CALL_ID, callId)
      }
    }
    return PendingIntent.getBroadcast(
      context,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}
