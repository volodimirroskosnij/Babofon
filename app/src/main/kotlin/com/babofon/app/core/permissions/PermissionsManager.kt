package com.babofon.app.core.permissions

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import androidx.compose.runtime.Immutable
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class PermissionOverviewState(
  val contactsGranted: Boolean = false,
  val phoneAndCallLogGranted: Boolean = false,
  val smsGranted: Boolean = false,
  val notificationsGranted: Boolean = false,
  val bluetoothGranted: Boolean = false,
  val isDefaultDialer: Boolean = false,
  val isDefaultSms: Boolean = false,
) {
  val coreGranted: Boolean
    get() = contactsGranted &&
      phoneAndCallLogGranted &&
      smsGranted

  val allRuntimeGranted: Boolean
    get() = coreGranted &&
      notificationsGranted &&
      bluetoothGranted
}

@Singleton
class PermissionsManager @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  val corePermissions: Array<String> = arrayOf(
    Manifest.permission.READ_CONTACTS,
    Manifest.permission.WRITE_CONTACTS,
    Manifest.permission.GET_ACCOUNTS,
    Manifest.permission.CALL_PHONE,
    Manifest.permission.READ_PHONE_STATE,
    Manifest.permission.READ_PHONE_NUMBERS,
    Manifest.permission.ANSWER_PHONE_CALLS,
    Manifest.permission.READ_CALL_LOG,
    Manifest.permission.WRITE_CALL_LOG,
    Manifest.permission.READ_SMS,
    Manifest.permission.SEND_SMS,
    Manifest.permission.RECEIVE_SMS,
  )

  val requiredPermissions: Array<String> = buildList {
    addAll(corePermissions)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      add(Manifest.permission.POST_NOTIFICATIONS)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      add(Manifest.permission.BLUETOOTH_CONNECT)
    }
  }.toTypedArray()

  fun areCoreRuntimePermissionsGranted(): Boolean =
    corePermissions.all(::hasPermission)

  suspend fun snapshotAsync(): PermissionOverviewState = withContext(Dispatchers.Default) {
    snapshot()
  }

  @SuppressLint("InlinedApi")
  fun snapshot(): PermissionOverviewState {
    val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      hasAll(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val bluetoothGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      hasAll(Manifest.permission.BLUETOOTH_CONNECT)
    } else {
      true
    }
    return PermissionOverviewState(
      contactsGranted = hasAll(
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.WRITE_CONTACTS,
        Manifest.permission.GET_ACCOUNTS,
      ),
      phoneAndCallLogGranted = hasAll(
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_PHONE_NUMBERS,
        Manifest.permission.ANSWER_PHONE_CALLS,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.WRITE_CALL_LOG,
      ),
      smsGranted = hasAll(
        Manifest.permission.READ_SMS,
        Manifest.permission.SEND_SMS,
        Manifest.permission.RECEIVE_SMS,
      ),
      notificationsGranted = notificationsGranted,
      bluetoothGranted = bluetoothGranted,
      isDefaultDialer = isRoleHeld(ROLE_DIALER),
      isDefaultSms = isRoleHeld(ROLE_SMS),
    )
  }

  fun createRoleIntent(role: String): Intent? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val roleManager = context.getSystemService(RoleManager::class.java) ?: return null
      if (!roleManager.isRoleAvailable(role)) return null
      return roleManager.createRequestRoleIntent(role)
    }
    return when (role) {
      ROLE_DIALER -> Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).putExtra(
        TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME,
        context.packageName,
      )
      ROLE_SMS -> Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(
        Telephony.Sms.Intents.EXTRA_PACKAGE_NAME,
        context.packageName,
      )
      else -> null
    }
  }

  fun isRoleHeld(role: String): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
      return roleManager.isRoleHeld(role)
    }
    return when (role) {
      ROLE_DIALER -> runCatching {
        context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage == context.packageName
      }.getOrDefault(false)
      ROLE_SMS -> runCatching {
        Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
      }.getOrDefault(false)
      else -> false
    }
  }

  companion object {
    const val ROLE_DIALER = "android.app.role.DIALER"
    const val ROLE_SMS = "android.app.role.SMS"
  }

  fun createRoleOrSwitchIntent(role: String): Intent {
    if (!isRoleHeld(role)) {
      createRoleIntent(role)?.let { return it }
    }
    return Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
  }

  fun createAppSettingsIntent(): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
      data = Uri.fromParts("package", context.packageName, null)
    }

  fun hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

  private fun hasAll(vararg permissions: String): Boolean =
    permissions.all(::hasPermission)
}
