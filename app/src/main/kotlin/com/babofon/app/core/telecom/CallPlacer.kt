package com.babofon.app.core.telecom

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import com.babofon.app.R
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.model.DefaultSimPreference
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface CallPlacementResult {
  object Placed : CallPlacementResult
  data class NeedsSimSelection(val number: String, val sims: List<SimSlotInfo>) : CallPlacementResult
  data class Failed(val reason: String) : CallPlacementResult
}

@Singleton
class CallPlacer @Inject constructor(
  @ApplicationContext private val context: Context,
  private val simManager: SimManager,
  private val appPreferences: AppPreferences,
) {
  private fun isEmergencyNumberInternal(number: String): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val telephony = context.getSystemService(TelephonyManager::class.java) ?: return false
      return runCatching { telephony.isEmergencyNumber(number) }.getOrDefault(false)
    }
    @Suppress("DEPRECATION")
    return runCatching { PhoneNumberUtils.isEmergencyNumber(number) }.getOrDefault(false)
  }

  suspend fun tryPlaceCall(rawNumber: String, simSlotOverride: Int? = null): CallPlacementResult =
    withContext(Dispatchers.IO) {
      val cleaned = rawNumber.trim()
      if (cleaned.isEmpty()) {
        return@withContext CallPlacementResult.Failed(
          AppLocaleManager.localizedContext(context).getString(R.string.call_error_empty_number),
        )
      }

      if (isEmergencyNumberInternal(cleaned)) {
        val result = placeWithHandleInternal(cleaned, handle = null)
        return@withContext if (result is CallPlacementResult.Placed) {
          result
        } else {
          dialViaSystemFallback(cleaned)
        }
      }

      val sims = simManager.getActiveSims()
      if (sims.size <= 1) {
        return@withContext placeWithHandleInternal(cleaned, sims.firstOrNull()?.phoneAccountHandle)
      }

      if (simSlotOverride != null) {
        val chosen = sims.firstOrNull { it.slotNumber == simSlotOverride }
          ?: return@withContext CallPlacementResult.NeedsSimSelection(cleaned, sims)
        return@withContext placeWithHandleInternal(cleaned, chosen.phoneAccountHandle)
      }

      val pref = appPreferences.settingsFlow.first().defaultSim
      when (pref) {
        DefaultSimPreference.SIM_1 -> {
          val chosen = sims.firstOrNull { it.slotNumber == 1 }
            ?: return@withContext CallPlacementResult.NeedsSimSelection(cleaned, sims)
          placeWithHandleInternal(cleaned, chosen.phoneAccountHandle)
        }
        DefaultSimPreference.SIM_2 -> {
          val chosen = sims.firstOrNull { it.slotNumber == 2 }
            ?: return@withContext CallPlacementResult.NeedsSimSelection(cleaned, sims)
          placeWithHandleInternal(cleaned, chosen.phoneAccountHandle)
        }
        DefaultSimPreference.ASK -> CallPlacementResult.NeedsSimSelection(cleaned, sims)
      }
    }

  suspend fun placeWithHandle(number: String, handle: PhoneAccountHandle?): CallPlacementResult =
    withContext(Dispatchers.IO) {
      placeWithHandleInternal(number, handle)
    }

  @SuppressLint("MissingPermission")
  private fun placeWithHandleInternal(number: String, handle: PhoneAccountHandle?): CallPlacementResult {
    val telecom = context.getSystemService(TelecomManager::class.java)
      ?: return CallPlacementResult.Failed(
        AppLocaleManager.localizedContext(context).getString(R.string.call_error_unavailable),
      )

    val uri = Uri.fromParts("tel", number.trim(), null)
    val extras = Bundle().apply {
      if (handle != null) {
        putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
      }
    }
    return runCatching {
      telecom.placeCall(uri, extras)
      CallPlacementResult.Placed
    }.getOrElse { err ->
      CallPlacementResult.Failed(
        err.message ?: AppLocaleManager.localizedContext(context).getString(R.string.call_error_failed),
      )
    }
  }

  private fun dialViaSystemFallback(number: String): CallPlacementResult = runCatching {
    val dialUri = Uri.fromParts("tel", number, null)
    val baseIntent = Intent(Intent.ACTION_DIAL, dialUri).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val externalHandler = runCatching {
      @Suppress("DEPRECATION")
      context.packageManager.queryIntentActivities(baseIntent, 0)
        .firstOrNull { it.activityInfo?.packageName != context.packageName }
    }.getOrNull()
    if (externalHandler != null) {
      baseIntent.setClassName(
        externalHandler.activityInfo.packageName,
        externalHandler.activityInfo.name,
      )
      context.startActivity(baseIntent)
      CallPlacementResult.Placed
    } else {
      val emergencyIntent = Intent("com.android.phone.EmergencyDialer.DIAL", dialUri).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(emergencyIntent)
      CallPlacementResult.Placed
    }
  }.getOrElse { err ->
    CallPlacementResult.Failed(
      err.message ?: AppLocaleManager.localizedContext(context).getString(R.string.call_error_failed),
    )
  }
}
