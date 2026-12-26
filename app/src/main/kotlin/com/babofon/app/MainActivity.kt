package com.babofon.app

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.core.common.AppLauncherIconManager
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.common.SmsIntentParser
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.datastore.UserSettings
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.updates.GitHubUpdateRepository
import com.babofon.app.feature.incall.CallController
import com.babofon.app.feature.incall.CallNotificationManager
import com.babofon.app.feature.messages.notification.SmsNotificationManager
import com.babofon.app.navigation.BabofonNavHost
import com.babofon.app.navigation.MainTab
import com.babofon.app.ui.theme.BabofonTheme
import com.babofon.app.ui.theme.BuiltinThemeIds
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

data class ExternalSmsLaunch(
  val threadId: Long = -1L,
  val address: String = "",
  val body: String = "",
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

  companion object {
    private const val STATE_DIAL_NUMBER = "state_external_dial_number"
    private const val STATE_EXTERNAL_TAB = "state_external_tab"
    private const val STATE_SMS_THREAD_ID = "state_external_sms_thread_id"
    private const val STATE_SMS_ADDRESS = "state_external_sms_address"
    private const val STATE_SMS_BODY = "state_external_sms_body"
    private const val STATE_HAS_SMS = "state_external_sms_present"
  }

  @Inject lateinit var appPreferences: AppPreferences
  @Inject lateinit var permissionsManager: PermissionsManager
  @Inject lateinit var gitHubUpdateRepository: GitHubUpdateRepository
  @Inject lateinit var appLauncherIconManager: AppLauncherIconManager
  @Inject lateinit var callController: CallController

  private var externalDialNumber by mutableStateOf<String?>(null)
  private var externalSmsLaunch by mutableStateOf<ExternalSmsLaunch?>(null)
  private var externalTab by mutableStateOf<MainTab?>(null)
  private var desiredNewYearLauncherIcon: Boolean? = null
  private var lastAppliedNewYearLauncherIcon: Boolean? = null

  override fun attachBaseContext(newBase: Context) {
    super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
    )

    val startAtOnboarding = !permissionsManager.areCoreRuntimePermissionsGranted()
    val initialTab = resolveInitialTab(intent)
    if (savedInstanceState == null) {
      externalDialNumber = extractDialNumber(intent)
      externalSmsLaunch = extractSmsLaunch(intent)
    } else {
      externalDialNumber = savedInstanceState.getString(STATE_DIAL_NUMBER)
      externalTab = savedInstanceState.getString(STATE_EXTERNAL_TAB)?.let { tabName ->
        runCatching { MainTab.valueOf(tabName) }.getOrNull()
      }
      if (savedInstanceState.getBoolean(STATE_HAS_SMS, false)) {
        externalSmsLaunch = ExternalSmsLaunch(
          threadId = savedInstanceState.getLong(STATE_SMS_THREAD_ID, -1L),
          address = savedInstanceState.getString(STATE_SMS_ADDRESS, ""),
          body = savedInstanceState.getString(STATE_SMS_BODY, ""),
        )
      }
    }

    setContent {
      val settledSettings by appPreferences.settingsFlow.collectAsStateWithLifecycle(initialValue = null)
      val remotePacks by gitHubUpdateRepository.remoteThemePacks.collectAsStateWithLifecycle()
      val cacheLoaded by gitHubUpdateRepository.remoteThemeCacheLoaded.collectAsStateWithLifecycle()

      LaunchedEffect(settledSettings, remotePacks, cacheLoaded) {
        val settled = settledSettings
        if (settled != null && cacheLoaded) {
          val matchingPack = remotePacks.firstOrNull { it.id == settled.themePackId }
          val target = when {
            settled.themePackId == BuiltinThemeIds.DEFAULT -> false
            matchingPack != null -> matchingPack.usesNewYearLogo
            else -> null
          }
          desiredNewYearLauncherIcon = target
          if (lastAppliedNewYearLauncherIcon == null && target != null) {
            lastAppliedNewYearLauncherIcon = appLauncherIconManager.isNewYearIconEnabled()
          }
        }
      }

      val settings = settledSettings ?: UserSettings()
      BabofonTheme(
        themeMode = settings.themeMode,
        themePackId = settings.themePackId,
        remotePacks = remotePacks,
        festiveBackgroundEnabled = settings.festiveBackgroundEnabled,
        snowfallEnabled = settings.snowfallEnabled,
        garlandEnabled = settings.garlandEnabled,
      ) {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.background,
        ) {
          BabofonNavHost(
            startAtOnboarding = startAtOnboarding,
            initialTab = initialTab,
            externalTab = externalTab,
            onExternalTabConsumed = { externalTab = null },
            externalDialNumber = externalDialNumber,
            onExternalDialConsumed = { externalDialNumber = null },
            externalSmsLaunch = externalSmsLaunch,
            onExternalSmsConsumed = { externalSmsLaunch = null },
          )
        }
      }
    }
  }

  override fun onStop() {
    super.onStop()
    val desired = desiredNewYearLauncherIcon
    if (
      desired != null &&
      desired != lastAppliedNewYearLauncherIcon &&
      !isChangingConfigurations &&
      !callController.hasAnyTelecomCalls()
    ) {
      lastAppliedNewYearLauncherIcon = desired
      appLauncherIconManager.syncLauncherIconAsync(desired)
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putString(STATE_DIAL_NUMBER, externalDialNumber)
    externalTab?.let { outState.putString(STATE_EXTERNAL_TAB, it.name) }
    val sms = externalSmsLaunch
    if (sms != null) {
      outState.putBoolean(STATE_HAS_SMS, true)
      outState.putLong(STATE_SMS_THREAD_ID, sms.threadId)
      outState.putString(STATE_SMS_ADDRESS, sms.address)
      outState.putString(STATE_SMS_BODY, sms.body)
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (shouldSwitchTabOnIntent(intent)) {
      externalTab = resolveInitialTab(intent)
    }
    extractDialNumber(intent)?.let { externalDialNumber = it }
    extractSmsLaunch(intent)?.let { externalSmsLaunch = it }
  }

  private fun shouldSwitchTabOnIntent(intent: Intent?): Boolean {
    if (intent == null) return false
    if (InternalIntentGuard.isTrusted(intent)) {
      val hasTrustedExtra = runCatching {
        intent.getBooleanExtra(CallNotificationManager.EXTRA_OPEN_PHONE_TAB, false) ||
          intent.getBooleanExtra(SmsNotificationManager.EXTRA_OPEN_MESSAGES_TAB, false) ||
          intent.getLongExtra(SmsNotificationManager.EXTRA_OPEN_THREAD_ID, -1L) > 0L ||
          !intent.getStringExtra(SmsNotificationManager.EXTRA_OPEN_ADDRESS).isNullOrBlank()
      }.getOrDefault(false)
      if (hasTrustedExtra) return true
    }
    val action = intent.action
    return action == Intent.ACTION_SENDTO || action == Intent.ACTION_VIEW || action == Intent.ACTION_DIAL
  }

  private fun resolveInitialTab(intent: Intent?): MainTab {
    if (intent != null && InternalIntentGuard.isTrusted(intent)) {
      val trustedTab = runCatching {
        when {
          intent.getBooleanExtra(CallNotificationManager.EXTRA_OPEN_PHONE_TAB, false) -> MainTab.PHONE
          intent.getBooleanExtra(SmsNotificationManager.EXTRA_OPEN_MESSAGES_TAB, false) -> MainTab.MESSAGES
          intent.getLongExtra(SmsNotificationManager.EXTRA_OPEN_THREAD_ID, -1L) > 0L -> MainTab.MESSAGES
          !intent.getStringExtra(SmsNotificationManager.EXTRA_OPEN_ADDRESS).isNullOrBlank() -> MainTab.MESSAGES
          else -> null
        }
      }.getOrNull()
      if (trustedTab != null) return trustedTab
    }
    val action = intent?.action
    val hasSmsScheme = SmsIntentParser.isSmsScheme(runCatching { intent?.data?.scheme }.getOrNull())
    return when {
      action == Intent.ACTION_SENDTO || (action == Intent.ACTION_VIEW && hasSmsScheme) -> MainTab.MESSAGES
      else -> MainTab.PHONE
    }
  }

  private fun extractDialNumber(intent: Intent?): String? {
    val action = intent?.action ?: return null
    if (action != Intent.ACTION_DIAL && action != Intent.ACTION_VIEW) return null
    val data = runCatching { intent.data }.getOrNull()
    if (data == null) {
      return if (action == Intent.ACTION_DIAL) "" else null
    }
    if (!data.scheme.equals("tel", ignoreCase = true)) return null
    return data.schemeSpecificPart?.trim()?.take(128).orEmpty()
  }

  private fun extractSmsLaunch(intent: Intent?): ExternalSmsLaunch? {
    if (intent == null) return null
    if (InternalIntentGuard.isTrusted(intent)) {
      val internalLaunch = runCatching {
        val extraTid = intent.getLongExtra(SmsNotificationManager.EXTRA_OPEN_THREAD_ID, -1L)
        val extraAddr = intent.getStringExtra(SmsNotificationManager.EXTRA_OPEN_ADDRESS).orEmpty().take(128)
        if (extraTid > 0L || extraAddr.isNotBlank()) {
          ExternalSmsLaunch(threadId = extraTid, address = extraAddr)
        } else {
          null
        }
      }.getOrNull()
      if (internalLaunch != null) return internalLaunch
    }
    if (intent.action == Intent.ACTION_SENDTO || intent.action == Intent.ACTION_VIEW) {
      val parsed = runCatching { SmsIntentParser.parse(intent) }.getOrNull() ?: return null
      val address = parsed.recipients.firstOrNull().orEmpty().take(128)
      val body = parsed.body.take(4096)
      if (address.isNotBlank() || body.isNotBlank()) {
        return ExternalSmsLaunch(threadId = -1L, address = address, body = body)
      }
    }
    return null
  }
}
