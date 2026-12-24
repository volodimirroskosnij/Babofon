package com.babofon.app.core.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.babofon.app.core.datastore.UserSettings
import com.babofon.app.core.permissions.PermissionOverviewState
import com.babofon.app.ui.editor.IncomingCallLayoutConfig
import java.util.ArrayDeque

data class DiagnosticsSnapshot(
  val appVersionName: String,
  val appVersionCode: Long,
  val deviceManufacturer: String,
  val deviceModel: String,
  val androidRelease: String,
  val androidSdkInt: Int,
  val isDefaultDialer: Boolean,
  val isDefaultSms: Boolean,
  val hasCallPermission: Boolean,
  val hasContactsPermission: Boolean,
  val hasCallLogPermission: Boolean,
  val hasSmsPermission: Boolean,
  val hasNotificationPermission: Boolean,
  val hasCameraPermission: Boolean,
  val powerButtonEndsCallBehavior: Int,
  val batteryUnrestricted: Boolean = false,
  val silentUnknownCallersEnabled: Boolean,
  val cameraFlashBlockEnabled: Boolean,
  val enlargedContactPhoto: Boolean,
  val themePackId: String,
  val contactAccountFilterCount: Int = 0,
  val answerLeftOfDecline: Boolean,
  val ignoreButtonVisible: Boolean,
  val showIncomingLabels: Boolean,
  val recentErrors: List<String>,
)

/**
 * Privacy-safe diagnostics collector and formatter.
 * Never includes phone numbers, contact names, SMS text, or account emails.
 */
object DiagnosticsReportBuilder {
  private const val MAX_RECENT_ERRORS = 10
  private val recentErrors = ArrayDeque<String>(MAX_RECENT_ERRORS)

  fun recordNonFatalEvent(category: String, code: String) {
    val cleanCat = sanitizeToken(category, maxLen = 32)
    val cleanCode = sanitizeToken(code, maxLen = 64)
    if (cleanCat.isEmpty() || cleanCode.isEmpty()) return
    synchronized(recentErrors) {
      while (recentErrors.size >= MAX_RECENT_ERRORS) {
        recentErrors.removeFirst()
      }
      recentErrors.addLast("$cleanCat: $cleanCode")
    }
  }

  /** Maps raw network/system error messages to privacy-safe fixed codes (no hostnames/IPs/paths). */
  fun sanitizeErrorCode(raw: String?): String {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return "UNKNOWN_ERROR"
    val httpMatch = Regex("""HTTP\s+(\d{3})""", RegexOption.IGNORE_CASE).find(text)
    if (httpMatch != null) return "HTTP_${httpMatch.groupValues[1]}"
    val lower = text.lowercase()
    return when {
      "timeout" in lower || "timed out" in lower -> "TIMEOUT"
      "unknownhost" in lower || "unable to resolve" in lower || "no address" in lower -> "DNS_OR_OFFLINE"
      "ssl" in lower || "handshake" in lower || "cert" in lower -> "TLS_ERROR"
      "connect" in lower || "network" in lower || "socket" in lower || "reset" in lower -> "NETWORK_ERROR"
      "sha-256" in lower || "checksum" in lower -> "CHECKSUM_MISMATCH"
      "signature" in lower || "certificate mismatch" in lower -> "SIGNATURE_MISMATCH"
      "size limit" in lower -> "SIZE_LIMIT"
      "invalid" in lower || "format" in lower || "metadata" in lower -> "INVALID_METADATA"
      else -> "OPERATION_FAILED"
    }
  }

  private fun sanitizeToken(raw: String, maxLen: Int): String =
    raw
      .map { ch -> if (ch.isISOControl()) ' ' else ch }
      .joinToString("")
      .replace(Regex("""\s+"""), " ")
      .trim()
      .take(maxLen)

  fun recentEventsSnapshot(): List<String> = synchronized(recentErrors) {
    recentErrors.toList()
  }

  fun collectSnapshot(
    context: Context,
    appVersionName: String,
    appVersionCode: Long,
    permissions: PermissionOverviewState,
    settings: UserSettings,
    incomingLayout: IncomingCallLayoutConfig,
  ): DiagnosticsSnapshot {
    fun hasPerm(perm: String): Boolean =
      ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    val powerBehavior = runCatching {
      Settings.Secure.getInt(context.contentResolver, "incall_power_button_behavior", 1)
    }.getOrDefault(-1)

    val batteryUnrestricted = runCatching {
      context.getSystemService(PowerManager::class.java)
        ?.isIgnoringBatteryOptimizations(context.packageName) == true
    }.getOrDefault(false)

    return DiagnosticsSnapshot(
      appVersionName = appVersionName,
      appVersionCode = appVersionCode,
      deviceManufacturer = Build.MANUFACTURER.orEmpty(),
      deviceModel = Build.MODEL.orEmpty(),
      androidRelease = Build.VERSION.RELEASE.orEmpty(),
      androidSdkInt = Build.VERSION.SDK_INT,
      isDefaultDialer = permissions.isDefaultDialer,
      isDefaultSms = permissions.isDefaultSms,
      hasCallPermission = hasPerm(Manifest.permission.CALL_PHONE),
      hasContactsPermission = hasPerm(Manifest.permission.READ_CONTACTS),
      hasCallLogPermission = hasPerm(Manifest.permission.READ_CALL_LOG),
      hasSmsPermission = hasPerm(Manifest.permission.READ_SMS),
      hasNotificationPermission = permissions.notificationsGranted,
      hasCameraPermission = hasPerm(Manifest.permission.CAMERA),
      powerButtonEndsCallBehavior = powerBehavior,
      batteryUnrestricted = batteryUnrestricted,
      silentUnknownCallersEnabled = settings.silentUnknownCallersEnabled,
      cameraFlashBlockEnabled = settings.cameraFlashBlockEnabled,
      enlargedContactPhoto = settings.enlargedContactPhoto,
      themePackId = settings.themePackId,
      contactAccountFilterCount = settings.contactAccountFilterKeys.size,
      answerLeftOfDecline = incomingLayout.isAnswerLeftOfDecline(),
      ignoreButtonVisible = incomingLayout.ignore.visible,
      showIncomingLabels = incomingLayout.showLabels,
      recentErrors = recentEventsSnapshot(),
    )
  }

  fun formatReport(s: DiagnosticsSnapshot): String = buildString {
    fun yn(b: Boolean) = if (b) "YES" else "NO"
    val powerLabel = when (s.powerButtonEndsCallBehavior) {
      2 -> "END_CALL (2)"
      1 -> "SCREEN_OFF_ONLY (1)"
      else -> "UNKNOWN (${s.powerButtonEndsCallBehavior})"
    }
    appendLine("=== Babofon Diagnostics (No personal data) ===")
    appendLine("App: v${s.appVersionName} (code ${s.appVersionCode})")
    appendLine("Device: ${s.deviceManufacturer} ${s.deviceModel}".trim())
    appendLine("Android: ${s.androidRelease} (API ${s.androidSdkInt})")
    appendLine("Roles: dialer=${yn(s.isDefaultDialer)}, sms=${yn(s.isDefaultSms)}")
    appendLine(
      "Permissions: call=${yn(s.hasCallPermission)}, contacts=${yn(s.hasContactsPermission)}, " +
        "callLog=${yn(s.hasCallLogPermission)}, sms=${yn(s.hasSmsPermission)}, " +
        "notif=${yn(s.hasNotificationPermission)}, camera=${yn(s.hasCameraPermission)}",
    )
    appendLine("System PowerButtonBehavior: $powerLabel, BatteryUnrestricted=${yn(s.batteryUnrestricted)}")
    val accountFilterLabel = if (s.contactAccountFilterCount == 0) "ALL" else "CUSTOM(${s.contactAccountFilterCount})"
    appendLine(
      "Settings: silentUnknown=${yn(s.silentUnknownCallersEnabled)}, " +
        "cameraFlashBlock=${yn(s.cameraFlashBlockEnabled)}, enlargedPhoto=${yn(s.enlargedContactPhoto)}, " +
        "theme=${s.themePackId}, accounts=$accountFilterLabel",
    )
    appendLine(
      "IncomingUI: order=${if (s.answerLeftOfDecline) "ANSWER_LEFT" else "DECLINE_LEFT"}, " +
        "ignoreVisible=${yn(s.ignoreButtonVisible)}, labels=${yn(s.showIncomingLabels)}",
    )
    if (s.recentErrors.isNotEmpty()) {
      appendLine("RecentEvents:")
      s.recentErrors.forEach { appendLine("  - $it") }
    } else {
      appendLine("RecentEvents: none")
    }
  }.trimEnd()
}
