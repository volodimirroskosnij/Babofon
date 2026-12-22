package com.babofon.app

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import com.babofon.app.core.common.AppLocaleManager
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class BabofonApp : Application() {

  override fun attachBaseContext(base: Context) {
    super.attachBaseContext(AppLocaleManager.wrapContext(base))
  }

  override fun onCreate() {
    super.onCreate()
    if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
      enableStrictMode()
    }
  }

  private fun enableStrictMode() {
    StrictMode.setThreadPolicy(
      StrictMode.ThreadPolicy.Builder()
        .detectDiskReads()
        .detectDiskWrites()
        .detectNetwork()
        .penaltyLog()
        .build()
    )
    StrictMode.setVmPolicy(
      StrictMode.VmPolicy.Builder()
        .detectLeakedClosableObjects()
        .detectActivityLeaks()
        .penaltyLog()
        .build()
    )
  }
}
