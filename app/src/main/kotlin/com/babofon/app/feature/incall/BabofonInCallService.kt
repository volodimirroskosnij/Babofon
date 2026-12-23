package com.babofon.app.feature.incall

import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class BabofonInCallService : InCallService() {

  @Inject lateinit var callController: CallController

  override fun onCreate() {
    super.onCreate()
    callController.attachService(this)
  }

  override fun onDestroy() {
    callController.detachService(this)
    super.onDestroy()
  }

  override fun onCallAdded(call: Call) {
    super.onCallAdded(call)
    callController.onCallAdded(call)
  }

  override fun onCallRemoved(call: Call) {
    super.onCallRemoved(call)
    callController.onCallRemoved(call)
  }

  @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
  override fun onCallAudioStateChanged(audioState: CallAudioState?) {
    super.onCallAudioStateChanged(audioState)
    callController.onCallAudioStateChanged(audioState)
  }

  override fun onBringToForeground(showDialpad: Boolean) {
    super.onBringToForeground(showDialpad)
    callController.openInCallScreen(showDialpad = showDialpad)
  }
}
