package com.babofon.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.babofon.app.feature.incall.CallNotificationManager
import com.babofon.app.feature.messages.notification.SmsNotificationManager
import java.security.SecureRandom

/**
 * Process-scoped nonce authenticating internal notification-forwarding intents so
 * third-party apps cannot spoof internal extras on exported [MainActivity].
 */
object InternalIntentGuard {
  private const val EXTRA_INTERNAL_TOKEN = "com.babofon.app.EXTRA_INTERNAL_TOKEN"

  private val processToken: String = ByteArray(16).let { bytes ->
    SecureRandom().nextBytes(bytes)
    bytes.joinToString("") { "%02x".format(it) }
  }

  fun stamp(intent: Intent): Intent = intent.putExtra(EXTRA_INTERNAL_TOKEN, processToken)

  fun isTrusted(intent: Intent?): Boolean {
    if (intent == null) return false
    val candidate = runCatching { intent.getStringExtra(EXTRA_INTERNAL_TOKEN) }.getOrNull()
    return !candidate.isNullOrEmpty() && candidate == processToken
  }
}

/**
 * Non-exported trampoline activity used by Babofon's own notification PendingIntents.
 * Because it is not exported, external apps cannot launch it, while our own PendingIntents
 * continue to work seamlessly across process restarts.
 */
class NotificationTrampolineActivity : Activity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val incoming = intent
    val forward = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      if (incoming != null) {
        runCatching {
          if (incoming.getBooleanExtra(CallNotificationManager.EXTRA_OPEN_PHONE_TAB, false)) {
            putExtra(CallNotificationManager.EXTRA_OPEN_PHONE_TAB, true)
          }
          if (incoming.getBooleanExtra(SmsNotificationManager.EXTRA_OPEN_MESSAGES_TAB, false)) {
            putExtra(SmsNotificationManager.EXTRA_OPEN_MESSAGES_TAB, true)
          }
          val threadId = incoming.getLongExtra(SmsNotificationManager.EXTRA_OPEN_THREAD_ID, -1L)
          if (threadId > 0L) {
            putExtra(SmsNotificationManager.EXTRA_OPEN_THREAD_ID, threadId)
          }
          val address = incoming.getStringExtra(SmsNotificationManager.EXTRA_OPEN_ADDRESS)
          if (!address.isNullOrBlank()) {
            putExtra(SmsNotificationManager.EXTRA_OPEN_ADDRESS, address)
          }
        }
      }
      InternalIntentGuard.stamp(this)
    }
    runCatching { startActivity(forward) }
    finish()
  }

  companion object {
    fun createIntent(context: Context): Intent =
      Intent(context, NotificationTrampolineActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
  }
}
