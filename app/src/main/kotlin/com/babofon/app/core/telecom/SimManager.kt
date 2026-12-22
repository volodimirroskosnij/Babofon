package com.babofon.app.core.telecom

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class SimSlotInfo(
  val slotNumber: Int,
  val subscriptionId: Int,
  val displayName: String,
  val carrierName: String,
  val phoneAccountHandle: PhoneAccountHandle?,
)

@Singleton
class SimManager @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private class SimCacheSnapshot(
    val sims: List<SimSlotInfo>,
    val slotBySubId: Map<Int, Int>,
    val slotByHandleId: Map<String, Int>,
    val slotByHandle: Map<PhoneAccountHandle, Int>,
    val updatedAtMillis: Long,
  )

  private val subscriptionManager: SubscriptionManager?
    get() = context.getSystemService(SubscriptionManager::class.java)

  private val telecomManager: TelecomManager?
    get() = context.getSystemService(TelecomManager::class.java)

  private val telephonyManager: TelephonyManager?
    get() = context.getSystemService(TelephonyManager::class.java)

  private val cacheLock = Any()
  private val listenerLock = Any()
  @Volatile
  private var cacheSnapshot: SimCacheSnapshot? = null
  @Volatile
  private var listenerRegistered = false
  private val extraHandleSubIds = ConcurrentHashMap<PhoneAccountHandle, Int>()
  private var subscriptionsListener: SubscriptionManager.OnSubscriptionsChangedListener? = null

  private fun createSubscriptionsListener(): SubscriptionManager.OnSubscriptionsChangedListener =
    object : SubscriptionManager.OnSubscriptionsChangedListener() {
      override fun onSubscriptionsChanged() {
        invalidate()
      }
    }

  fun invalidate() {
    cacheSnapshot = null
    extraHandleSubIds.clear()
  }

  suspend fun getActiveSimsAsync(): List<SimSlotInfo> = withContext(Dispatchers.IO) {
    getActiveSims()
  }

  suspend fun refreshActiveSims(): List<SimSlotInfo> = withContext(Dispatchers.IO) {
    invalidate()
    getActiveSims()
  }

  fun getActiveSims(): List<SimSlotInfo> = getOrBuildSnapshot().sims

  @SuppressLint("MissingPermission")
  fun resolveSimSlot(accountId: String?, handle: PhoneAccountHandle? = null): Int? {
    val snapshot = getOrBuildSnapshot()
    if (handle != null) {
      snapshot.slotByHandle[handle]?.let { return it }
      val cachedSubId = extraHandleSubIds[handle]
      if (cachedSubId != null && cachedSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
        snapshot.slotBySubId[cachedSubId]?.let { return it }
      }
      val handleSubId = subscriptionIdOf(handle)
      if (handleSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
        extraHandleSubIds[handle] = handleSubId
        snapshot.slotBySubId[handleSubId]?.let { return it }
      }
    }

    val targetId = handle?.id?.takeIf { it.isNotBlank() }
      ?: accountId?.takeIf { it.isNotBlank() }
      ?: return null

    snapshot.slotByHandleId[targetId]?.let { return it }
    targetId.toIntOrNull()?.let { subId ->
      snapshot.slotBySubId[subId]?.let { return it }
    }
    return null
  }

  private fun getOrBuildSnapshot(): SimCacheSnapshot {
    ensureSubscriptionListenerRegistered()
    val now = System.currentTimeMillis()
    val ttlMs = if (listenerRegistered) 30_000L else 10_000L
    val current = cacheSnapshot
    if (current != null && now - current.updatedAtMillis < ttlMs) {
      return current
    }
    synchronized(cacheLock) {
      val doubleChecked = cacheSnapshot
      if (doubleChecked != null && now - doubleChecked.updatedAtMillis < ttlMs) {
        return doubleChecked
      }
      return buildSnapshot(now).also { cacheSnapshot = it }
    }
  }

  @Volatile
  private var listenerScheduled = false

  @SuppressLint("MissingPermission")
  private fun ensureSubscriptionListenerRegistered() {
    if (listenerRegistered || listenerScheduled) return
    val hasPerm = ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.READ_PHONE_STATE,
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasPerm) return
    synchronized(listenerLock) {
      if (listenerRegistered || listenerScheduled) return
      val sm = subscriptionManager ?: return
      listenerScheduled = true
      val registerBlock = Runnable {
        synchronized(listenerLock) {
          if (listenerRegistered) return@Runnable
          val listener = subscriptionsListener ?: createSubscriptionsListener().also { subscriptionsListener = it }
          runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
              sm.addOnSubscriptionsChangedListener(context.mainExecutor, listener)
            } else {
              @Suppress("DEPRECATION")
              sm.addOnSubscriptionsChangedListener(listener)
            }
          }.onSuccess {
            listenerRegistered = true
          }.onFailure {
            listenerScheduled = false
          }
        }
      }
      if (Looper.myLooper() == Looper.getMainLooper()) {
        registerBlock.run()
      } else {
        Handler(Looper.getMainLooper()).post(registerBlock)
      }
    }
  }

  @SuppressLint("MissingPermission")
  private fun buildSnapshot(nowMillis: Long): SimCacheSnapshot {
    val subs: List<SubscriptionInfo> = runCatching {
      subscriptionManager?.activeSubscriptionInfoList.orEmpty()
    }.getOrDefault(emptyList())

    val allAccounts: List<PhoneAccountHandle> = runCatching {
      telecomManager?.callCapablePhoneAccounts.orEmpty()
    }.getOrDefault(emptyList())

    val simAccounts = allAccounts.filter { handle ->
      runCatching {
        telecomManager?.getPhoneAccount(handle)?.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION) == true
      }.getOrDefault(false)
    }.ifEmpty { allAccounts }

    val sims: List<SimSlotInfo> = if (subs.isEmpty()) {
      simAccounts.mapIndexed { index, handle ->
        val label = runCatching {
          telecomManager?.getPhoneAccount(handle)?.label?.toString()
        }.getOrNull().orEmpty()
        SimSlotInfo(
          slotNumber = index + 1,
          subscriptionId = -1,
          displayName = label.ifBlank { "SIM ${index + 1}" },
          carrierName = label,
          phoneAccountHandle = handle,
        )
      }
    } else {
      val usedHandles = HashSet<PhoneAccountHandle>()
      subs.sortedBy { it.simSlotIndex }.mapIndexed { idx, sub ->
        val slotNum = if (sub.simSlotIndex >= 0) sub.simSlotIndex + 1 else idx + 1
        val matchedHandle = matchPhoneAccount(sub, simAccounts, usedHandles, idx)
        if (matchedHandle != null) {
          usedHandles += matchedHandle
        }
        SimSlotInfo(
          slotNumber = slotNum,
          subscriptionId = sub.subscriptionId,
          displayName = sub.displayName?.toString()?.takeIf { it.isNotBlank() } ?: "SIM $slotNum",
          carrierName = sub.carrierName?.toString().orEmpty(),
          phoneAccountHandle = matchedHandle,
        )
      }
    }

    val slotBySubId = HashMap<Int, Int>(sims.size * 2)
    val slotByHandleId = HashMap<String, Int>(sims.size * 2)
    val slotByHandle = HashMap<PhoneAccountHandle, Int>(sims.size * 2)
    sims.forEach { sim ->
      if (sim.subscriptionId >= 0) {
        slotBySubId[sim.subscriptionId] = sim.slotNumber
      }
      sim.phoneAccountHandle?.let { handle ->
        slotByHandle[handle] = sim.slotNumber
        if (handle.id.isNotBlank()) {
          slotByHandleId[handle.id] = sim.slotNumber
        }
      }
    }

    return SimCacheSnapshot(
      sims = sims,
      slotBySubId = slotBySubId,
      slotByHandleId = slotByHandleId,
      slotByHandle = slotByHandle,
      updatedAtMillis = nowMillis,
    )
  }

  @SuppressLint("MissingPermission")
  private fun matchPhoneAccount(
    sub: SubscriptionInfo,
    accounts: List<PhoneAccountHandle>,
    usedHandles: Set<PhoneAccountHandle>,
    fallbackIndex: Int,
  ): PhoneAccountHandle? {
    val subId = sub.subscriptionId
    val subIdStr = subId.toString()
    val iccId = runCatching { sub.iccId?.trim() }.getOrNull().orEmpty()
    val available = accounts.filterNot { it in usedHandles }

    return available.firstOrNull { handle ->
      val handleSubId = subscriptionIdOf(handle)
      handleSubId == subId ||
        handle.id == subIdStr ||
        (iccId.isNotEmpty() && handle.id.equals(iccId, ignoreCase = true))
    } ?: available.firstOrNull { handle ->
      val label = runCatching { telecomManager?.getPhoneAccount(handle)?.label?.toString() }.getOrNull()
      !label.isNullOrBlank() && label == sub.displayName?.toString()
    } ?: available.getOrNull(fallbackIndex) ?: available.firstOrNull()
  }

  @SuppressLint("MissingPermission")
  private fun subscriptionIdOf(handle: PhoneAccountHandle): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      runCatching { telephonyManager?.getSubscriptionId(handle) }
        .getOrNull() ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID
    } else {
      handle.id?.toIntOrNull() ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID
    }
}
