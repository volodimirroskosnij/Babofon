package com.babofon.app.feature.incall

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

object FlashSuppressionPolicy {
  const val MAX_ATTEMPTS_PER_CAMERA = 30
  const val MIN_RETRY_INTERVAL_MS = 40L
  const val SAFETY_TIMEOUT_MS = 180_000L

  fun shouldAttemptForceOff(
    isSuppressing: Boolean,
    torchEnabled: Boolean,
    attemptsSoFar: Int,
    elapsedSinceLastAttemptMs: Long,
  ): Boolean {
    if (!isSuppressing || !torchEnabled) return false
    if (attemptsSoFar >= MAX_ATTEMPTS_PER_CAMERA) return false
    if (attemptsSoFar > 0 && elapsedSinceLastAttemptMs < MIN_RETRY_INTERVAL_MS) return false
    return true
  }
}

/**
 * Turns off camera flash / torch blinking while an incoming call is ignored,
 * without touching user flashlight usage once the ignored call ends or is answered.
 */
@Singleton
class CallFlashSuppressor @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private val lock = Any()
  private val mainHandler = Handler(Looper.getMainLooper())
  private val scope = CoroutineScope(
    SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> },
  )

  private var suppressing: Boolean = false
  private var sessionToken: Long = 0L
  private var torchCallback: CameraManager.TorchCallback? = null
  private var pulseJob: Job? = null
  private var timeoutJob: Job? = null
  private val attemptsByCamera = HashMap<String, Int>()
  private val lastAttemptMsByCamera = HashMap<String, Long>()

  fun startSuppressing() {
    val cameraManager = runCatching {
      context.getSystemService(CameraManager::class.java)
    }.getOrNull() ?: return

    val token: Long
    synchronized(lock) {
      suppressing = true
      sessionToken += 1L
      token = sessionToken
      attemptsByCamera.clear()
      lastAttemptMsByCamera.clear()
      pulseJob?.cancel()
      timeoutJob?.cancel()

      if (torchCallback == null) {
        val cb = object : CameraManager.TorchCallback() {
          override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            handleTorchModeChanged(cameraManager, cameraId, enabled)
          }
        }
        val registered = runCatching {
          cameraManager.registerTorchCallback(cb, mainHandler)
        }.isSuccess
        if (registered) {
          torchCallback = cb
        }
      }

      pulseJob = scope.launch {
        val flashCameras = resolveFlashCameraIds(cameraManager)
        if (flashCameras.isEmpty()) return@launch
        turnOffAllIfActive(cameraManager, flashCameras, token)
        delay(150L)
        turnOffAllIfActive(cameraManager, flashCameras, token)
        delay(350L)
        turnOffAllIfActive(cameraManager, flashCameras, token)
      }

      timeoutJob = scope.launch {
        delay(FlashSuppressionPolicy.SAFETY_TIMEOUT_MS)
        stopSuppressingIfToken(token)
      }
    }
  }

  fun stopSuppressing() {
    val cameraManager = runCatching {
      context.getSystemService(CameraManager::class.java)
    }.getOrNull()
    val callbackToUnregister: CameraManager.TorchCallback?
    synchronized(lock) {
      if (!suppressing && torchCallback == null && pulseJob == null && timeoutJob == null) {
        return
      }
      suppressing = false
      sessionToken += 1L
      pulseJob?.cancel()
      pulseJob = null
      timeoutJob?.cancel()
      timeoutJob = null
      callbackToUnregister = torchCallback
      torchCallback = null
      attemptsByCamera.clear()
      lastAttemptMsByCamera.clear()
    }
    if (callbackToUnregister != null && cameraManager != null) {
      runCatching { cameraManager.unregisterTorchCallback(callbackToUnregister) }
    }
  }

  private fun stopSuppressingIfToken(expectedToken: Long) {
    val shouldStop = synchronized(lock) { suppressing && sessionToken == expectedToken }
    if (shouldStop) {
      stopSuppressing()
    }
  }

  private fun handleTorchModeChanged(
    cameraManager: CameraManager,
    cameraId: String,
    enabled: Boolean,
  ) {
    if (!enabled) return
    val now = SystemClock.elapsedRealtime()
    val allowed = synchronized(lock) {
      val attempts = attemptsByCamera[cameraId] ?: 0
      val lastAttempt = lastAttemptMsByCamera[cameraId] ?: 0L
      val elapsed = (now - lastAttempt).coerceAtLeast(0L)
      val shouldForce = FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = suppressing,
        torchEnabled = enabled,
        attemptsSoFar = attempts,
        elapsedSinceLastAttemptMs = elapsed,
      )
      if (shouldForce) {
        attemptsByCamera[cameraId] = attempts + 1
        lastAttemptMsByCamera[cameraId] = now
      }
      shouldForce
    }
    if (allowed) {
      scope.launch {
        turnOffCamera(cameraManager, cameraId)
      }
    }
  }

  private fun turnOffAllIfActive(
    cameraManager: CameraManager,
    cameraIds: List<String>,
    expectedToken: Long,
  ) {
    val active = synchronized(lock) { suppressing && sessionToken == expectedToken }
    if (!active) return
    cameraIds.forEach { id ->
      turnOffCamera(cameraManager, id)
    }
  }

  private fun turnOffCamera(cameraManager: CameraManager, cameraId: String) {
    runCatching {
      cameraManager.setTorchMode(cameraId, false)
    }
  }

  private fun resolveFlashCameraIds(cameraManager: CameraManager): List<String> = runCatching {
    val back = ArrayList<String>()
    val other = ArrayList<String>()
    cameraManager.cameraIdList.forEach { id ->
      val chars = runCatching { cameraManager.getCameraCharacteristics(id) }.getOrNull() ?: return@forEach
      val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
      if (!hasFlash) return@forEach
      val facing = chars.get(CameraCharacteristics.LENS_FACING)
      if (facing == CameraCharacteristics.LENS_FACING_BACK) {
        back.add(id)
      } else {
        other.add(id)
      }
    }
    back + other
  }.getOrDefault(emptyList())
}
