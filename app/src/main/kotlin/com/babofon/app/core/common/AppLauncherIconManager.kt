package com.babofon.app.core.common

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppLauncherIconManager @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  companion object {
    private const val ALIAS_DEFAULT = "com.babofon.app.MainActivityAliasDefault"
    private const val ALIAS_NEW_YEAR = "com.babofon.app.MainActivityAliasNewYear"
  }

  private val iconLock = Any()
  private val scope = CoroutineScope(
    SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> },
  )

  fun isNewYearIconEnabled(): Boolean = runCatching {
    val pm = context.packageManager
    val defaultComponent = ComponentName(context, ALIAS_DEFAULT)
    val newYearComponent = ComponentName(context, ALIAS_NEW_YEAR)
    pm.getComponentEnabledSetting(newYearComponent) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
      pm.getComponentEnabledSetting(defaultComponent) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
  }.getOrDefault(false)

  fun syncLauncherIconAsync(useNewYear: Boolean) {
    scope.launch {
      runCatching { syncLauncherIcon(useNewYear) }
    }
  }

  fun syncLauncherIcon(useNewYear: Boolean) = synchronized(iconLock) {
    val pm = context.packageManager
    val defaultComponent = ComponentName(context, ALIAS_DEFAULT)
    val newYearComponent = ComponentName(context, ALIAS_NEW_YEAR)

    val defaultState = pm.getComponentEnabledSetting(defaultComponent)
    val newYearState = pm.getComponentEnabledSetting(newYearComponent)

    val isCurrentlyNewYear = newYearState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
      defaultState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    val isCurrentlyDefault = (defaultState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
      defaultState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) &&
      (newYearState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
        newYearState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)

    if (useNewYear && isCurrentlyNewYear) return
    if (!useNewYear && isCurrentlyDefault) return

    if (useNewYear) {
      pm.setComponentEnabledSetting(
        newYearComponent,
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        PackageManager.DONT_KILL_APP,
      )
      pm.setComponentEnabledSetting(
        defaultComponent,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP,
      )
    } else {
      pm.setComponentEnabledSetting(
        defaultComponent,
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        PackageManager.DONT_KILL_APP,
      )
      pm.setComponentEnabledSetting(
        newYearComponent,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP,
      )
    }
  }
}
