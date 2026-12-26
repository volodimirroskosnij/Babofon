package com.babofon.app.feature.incall

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telecom.TelecomManager
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import com.babofon.app.NotificationTrampolineActivity
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.data.calllog.UnreadMissedCall
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CallNotificationManager @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  companion object {
    const val CHANNEL_INCOMING = "calls_incoming_v1"
    const val CHANNEL_ONGOING = "calls_ongoing_v3"
    private val LEGACY_CHANNELS = listOf("calls_ongoing_v1", "calls_ongoing_v2", "calls_missed_v1")
    const val CHANNEL_MISSED = "calls_missed_v2"
    const val INCOMING_NOTIFICATION_ID = 4001
    const val ONGOING_NOTIFICATION_ID = 4002
    const val MISSED_NOTIFICATION_ID = 4003
    const val EXTRA_OPEN_PHONE_TAB = "extra_open_phone_tab"
  }

  private val manager: NotificationManager?
    get() = context.getSystemService(NotificationManager::class.java)

  private fun resCtx(): Context = AppLocaleManager.localizedContext(context)

  fun ensureChannels() {
    val nm = manager ?: return
    val loc = resCtx()
    LEGACY_CHANNELS.forEach { legacyId -> runCatching { nm.deleteNotificationChannel(legacyId) } }
    val incoming = NotificationChannel(
      CHANNEL_INCOMING,
      loc.getString(R.string.notif_channel_incoming),
      NotificationManager.IMPORTANCE_HIGH,
    ).apply {
      setSound(null, null)
      enableVibration(false)
      lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    }
    val ongoing = NotificationChannel(
      CHANNEL_ONGOING,
      loc.getString(R.string.notif_channel_ongoing),
      NotificationManager.IMPORTANCE_DEFAULT,
    ).apply {
      setSound(null, null)
      enableVibration(false)
      lockscreenVisibility = Notification.VISIBILITY_PRIVATE
    }
    val missed = NotificationChannel(
      CHANNEL_MISSED,
      loc.getString(R.string.notif_channel_missed),
      NotificationManager.IMPORTANCE_DEFAULT,
    ).apply {
      lockscreenVisibility = Notification.VISIBILITY_PRIVATE
    }
    nm.createNotificationChannel(incoming)
    nm.createNotificationChannel(ongoing)
    nm.createNotificationChannel(missed)
  }

  @SuppressLint("MissingPermission")
  fun showIncomingCallNotification(
    call: ActiveCallUi,
    answerLeftOfDecline: Boolean = false,
    showIgnoreAction: Boolean = true,
  ) {
    ensureChannels()
    val nm = manager ?: return
    val loc = resCtx()

    val fullScreenPending = fullScreenInCallPendingIntent()
    val answerPending = answerInCallPendingIntent(call.callId)
    val declinePending = actionPendingIntent(CallActionReceiver.ACTION_DECLINE, 102, call.callId)
    val ignorePending = actionPendingIntent(CallActionReceiver.ACTION_IGNORE, 103, call.callId)
    val callerName = call.displayName.ifBlank { loc.getString(R.string.call_unknown_number) }
    val caller = Person.Builder().setName(callerName).build()

    val builder = NotificationCompat.Builder(context, CHANNEL_INCOMING)
      .setSmallIcon(R.drawable.ic_notif_call)
      .setContentTitle(callerName)
      .setContentText(loc.getString(R.string.notif_incoming_call))
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setAutoCancel(false)
      .addPerson(caller)
      .setContentIntent(fullScreenPending)
      .setFullScreenIntent(fullScreenPending, true)

    if (answerLeftOfDecline) {
      builder.addAction(R.drawable.ic_call, loc.getString(R.string.call_action_answer), answerPending)
      if (showIgnoreAction) {
        builder.addAction(R.drawable.ic_notifications_off, loc.getString(R.string.call_action_ignore), ignorePending)
      }
      builder.addAction(R.drawable.ic_call_end, loc.getString(R.string.call_action_decline), declinePending)
    } else {
      builder.addAction(R.drawable.ic_call_end, loc.getString(R.string.call_action_decline), declinePending)
      if (showIgnoreAction) {
        builder.addAction(R.drawable.ic_notifications_off, loc.getString(R.string.call_action_ignore), ignorePending)
      }
      builder.addAction(R.drawable.ic_call, loc.getString(R.string.call_action_answer), answerPending)
    }

    runCatching { nm.notify(INCOMING_NOTIFICATION_ID, builder.build()) }
  }

  fun cancelIncomingNotification() {
    manager?.cancel(INCOMING_NOTIFICATION_ID)
  }

  @SuppressLint("MissingPermission")
  fun showMissedCallsNotification(missedCalls: List<UnreadMissedCall>) {
    if (missedCalls.isEmpty()) {
      cancelMissedCallNotification()
      return
    }
    ensureChannels()
    val nm = manager ?: return
    val loc = resCtx()

    val title = if (missedCalls.size == 1) {
      loc.getString(R.string.notif_missed_call_title)
    } else {
      loc.resources.getQuantityString(
        R.plurals.notif_missed_calls_title,
        missedCalls.size,
        missedCalls.size,
      )
    }
    val contentText = if (missedCalls.size == 1) {
      missedCalls.first().displayName
    } else {
      missedCalls.map { it.displayName }.distinct().take(3).joinToString(", ")
    }

    val openPhoneIntent = NotificationTrampolineActivity.createIntent(context).apply {
      putExtra(EXTRA_OPEN_PHONE_TAB, true)
    }
    val openPending = PendingIntent.getActivity(
      context,
      300,
      openPhoneIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val dismissPending = actionPendingIntent(CallActionReceiver.ACTION_DISMISS_MISSED, 301, -1)

    val publicVersion = NotificationCompat.Builder(context, CHANNEL_MISSED)
      .setSmallIcon(R.drawable.ic_call_missed)
      .setContentTitle(title)
      .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .build()

    val notification = NotificationCompat.Builder(context, CHANNEL_MISSED)
      .setSmallIcon(R.drawable.ic_call_missed)
      .setContentTitle(title)
      .setContentText(contentText)
      .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(publicVersion)
      .setAutoCancel(true)
      .setOnlyAlertOnce(true)
      .setWhen(missedCalls.first().timestampMillis)
      .setShowWhen(true)
      .setContentIntent(openPending)
      .setDeleteIntent(dismissPending)
      .build()

    runCatching { nm.notify(MISSED_NOTIFICATION_ID, notification) }
  }

  fun cancelMissedCallNotification() {
    manager?.cancel(MISSED_NOTIFICATION_ID)
  }

  @SuppressLint("MissingPermission")
  fun cancelSystemMissedCallsNotification() {
    runCatching {
      context.getSystemService(TelecomManager::class.java)?.cancelMissedCallsNotification()
    }
  }

  fun buildOngoingCallNotification(call: ActiveCallUi, isMuted: Boolean): Notification {
    ensureChannels()
    val loc = resCtx()
    val contentPending = fullScreenInCallPendingIntent()
    val hangupPending = actionPendingIntent(CallActionReceiver.ACTION_HANGUP, 201, call.callId)
    val mutePending = actionPendingIntent(CallActionReceiver.ACTION_TOGGLE_MUTE, 202, call.callId)

    val statusText = when (call.status) {
      CallStatus.HOLDING -> loc.getString(R.string.call_status_holding)
      CallStatus.DIALING, CallStatus.CONNECTING -> loc.getString(R.string.call_status_dialing)
      else -> loc.getString(R.string.notif_ongoing_call)
    }

    val muteLabel = loc.getString(
      if (isMuted) R.string.call_action_unmute else R.string.call_action_mute,
    )
    val callerName = call.displayName.ifBlank { loc.getString(R.string.call_unknown_number) }
    val caller = Person.Builder().setName(callerName).build()
    val publicVersion = NotificationCompat.Builder(context, CHANNEL_ONGOING)
      .setSmallIcon(R.drawable.ic_notif_call)
      .setContentTitle(statusText)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .build()

    val builder = NotificationCompat.Builder(context, CHANNEL_ONGOING)
      .setSmallIcon(R.drawable.ic_notif_call)
      .setContentTitle(callerName)
      .setContentText(statusText)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(publicVersion)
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

  /**
   * Standard non-CallStyle fallback used if `startForeground` is denied on Android 12+,
   * avoiding Android's `IllegalArgumentException` for non-foreground `CallStyle` notifications.
   */
  fun buildOngoingCallFallbackNotification(call: ActiveCallUi, isMuted: Boolean): Notification {
    ensureChannels()
    val loc = resCtx()
    val contentPending = fullScreenInCallPendingIntent()
    val hangupPending = actionPendingIntent(CallActionReceiver.ACTION_HANGUP, 201, call.callId)
    val mutePending = actionPendingIntent(CallActionReceiver.ACTION_TOGGLE_MUTE, 202, call.callId)
    val statusText = when (call.status) {
      CallStatus.HOLDING -> loc.getString(R.string.call_status_holding)
      CallStatus.DIALING, CallStatus.CONNECTING -> loc.getString(R.string.call_status_dialing)
      else -> loc.getString(R.string.notif_ongoing_call)
    }
    val muteLabel = loc.getString(
      if (isMuted) R.string.call_action_unmute else R.string.call_action_mute,
    )
    val callerName = call.displayName.ifBlank { loc.getString(R.string.call_unknown_number) }
    val publicVersion = NotificationCompat.Builder(context, CHANNEL_ONGOING)
      .setSmallIcon(R.drawable.ic_notif_call)
      .setContentTitle(statusText)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .build()
    val builder = NotificationCompat.Builder(context, CHANNEL_ONGOING)
      .setSmallIcon(R.drawable.ic_notif_call)
      .setContentTitle(callerName)
      .setContentText(statusText)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(publicVersion)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(contentPending)
      .addAction(R.drawable.ic_call_end, loc.getString(R.string.call_action_hangup), hangupPending)
      .addAction(0, muteLabel, mutePending)
    if (call.status == CallStatus.ACTIVE && call.connectTimeMillis > 0L) {
      builder.setWhen(call.connectTimeMillis)
      builder.setUsesChronometer(true)
    }
    return builder.build()
  }

  @SuppressLint("MissingPermission")
  fun showOngoingFallbackNotification(notification: Notification) {
    runCatching { manager?.notify(ONGOING_NOTIFICATION_ID, notification) }
  }

  fun cancelOngoingNotification() {
    manager?.cancel(ONGOING_NOTIFICATION_ID)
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

  private fun answerInCallPendingIntent(callId: Int): PendingIntent {
    val intent = Intent(context, InCallActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(InCallActivity.EXTRA_ANSWER_CALL_ID, callId)
    }
    return PendingIntent.getActivity(
      context,
      101,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun actionPendingIntent(action: String, requestCode: Int, callId: Int): PendingIntent {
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
