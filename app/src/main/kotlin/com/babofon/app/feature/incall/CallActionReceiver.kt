package com.babofon.app.feature.incall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class CallActionReceiver : BroadcastReceiver() {

  @Inject lateinit var callController: CallController

  override fun onReceive(context: Context, intent: Intent) {
    val callId = intent.getIntExtra(EXTRA_CALL_ID, -1)
    when (intent.action) {
      ACTION_ANSWER -> callController.answerRingingCall(callId, launchUi = true)
      ACTION_IGNORE -> callController.ignoreRingingCall(callId)
      ACTION_DECLINE -> callController.declineRingingCall(callId)
      ACTION_HANGUP -> {
        if (callId > 0) {
          callController.disconnectCall(callId)
        } else {
          callController.disconnectOngoingOrPrimaryCall()
        }
      }
      ACTION_TOGGLE_MUTE -> callController.toggleMute()
    }
  }

  companion object {
    const val ACTION_ANSWER = "com.babofon.app.CALL_ACTION_ANSWER"
    const val ACTION_IGNORE = "com.babofon.app.CALL_ACTION_IGNORE"
    const val ACTION_DECLINE = "com.babofon.app.CALL_ACTION_DECLINE"
    const val ACTION_HANGUP = "com.babofon.app.CALL_ACTION_HANGUP"
    const val ACTION_TOGGLE_MUTE = "com.babofon.app.CALL_ACTION_TOGGLE_MUTE"
    const val EXTRA_CALL_ID = "extra_call_id"
  }
}
