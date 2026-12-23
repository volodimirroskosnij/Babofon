package com.babofon.app.feature.incall

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

object FlashSuppressionPolicy {
  const val MAX_ATTEMPTS_PER_CAMERA = 1_000
  const val MIN_RETRY_INTERVAL_MS = 12L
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

  fun shouldUseCameraLock(
    cameraFlashBlockEnabled: Boolean,
    hasCameraPermission: Boolean,
  ): Boolean = cameraFlashBlockEnabled && hasCameraPermission
}

/**
 * Suppresses camera flash / torch blinking while an incoming call is ignored.
 *
 * - Always runs an ultra-fast dedicated-thread [CameraManager.TorchCallback] fallback that forces
 *   torch OFF immediately whenever the system flash notification pulses.
 * - When the user opts in and grants [Manifest.permission.CAMERA], also holds an idle [CameraDevice]
 *   handle (no preview, no capture session, no recording) for the duration of the ignored ring so
 *   Android's FlashNotificationsController receives CAMERA_IN_USE and cannot energize the LED at all.
 */
@Singleton
class CallFlashSuppressor @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private val lock = Any()
  private var flashHandler: Handler? = null

  private var suppressing: Boolean = false
  private var sessionToken: Long = 0L
  private var torchCallback: CameraManager.TorchCallback? = null
  private var heldCameraDevice: CameraDevice? = null
  private var timeoutRunnable: Runnable? = null
  private val burstRunnables = ArrayList<Runnable>()
  private val attemptsByCamera = HashMap<String, Int>()
  private val lastAttemptMsByCamera = HashMap<String, Long>()

  private fun ensureHandler(): Handler {
    synchronized(lock) {
      flashHandler?.let { return it }
      val thread = HandlerThread("BabofonFlashSuppressor", Process.THREAD_PRIORITY_URGENT_AUDIO).apply {
        start()
      }
      val handler = Handler(thread.looper)
      flashHandler = handler
      return handler
    }
  }

  @SuppressLint("MissingPermission")
  fun startSuppressing(useCameraLock: Boolean = false) {
    val cameraManager = runCatching {
      context.getSystemService(CameraManager::class.java)
    }.getOrNull() ?: return

    val handler = ensureHandler()
    val hasCameraPermission = ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.CAMERA,
    ) == PackageManager.PERMISSION_GRANTED
    val shouldLockCamera = FlashSuppressionPolicy.shouldUseCameraLock(
      cameraFlashBlockEnabled = useCameraLock,
      hasCameraPermission = hasCameraPermission,
    )

    val token: Long
    val previousCamera: CameraDevice?
    synchronized(lock) {
      suppressing = true
      sessionToken += 1L
      token = sessionToken
      attemptsByCamera.clear()
      lastAttemptMsByCamera.clear()
      cancelPendingRunnablesLocked(handler)
      previousCamera = heldCameraDevice
      heldCameraDevice = null

      val timeout = Runnable { stopSuppressingIfToken(token) }
      timeoutRunnable = timeout
      handler.postDelayed(timeout, FlashSuppressionPolicy.SAFETY_TIMEOUT_MS)
    }

    // Execute Camera2 binder IPC off the main thread on the urgent-priority flash handler.
    handler.post {
      if (previousCamera != null) {
        runCatching { previousCamera.close() }
      }
      val stillActive = synchronized(lock) { suppressing && sessionToken == token }
      if (!stillActive) return@post

      val flashCameras = resolveFlashCameraIds(cameraManager)
      if (flashCameras.isEmpty()) {
        stopSuppressingIfToken(token)
        return@post
      }

      val needsCallback = synchronized(lock) { suppressing && sessionToken == token && torchCallback == null }
      if (needsCallback) {
        val cb = object : CameraManager.TorchCallback() {
          override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            handleTorchModeChanged(cameraManager, cameraId, enabled)
          }
        }
        val registered = runCatching {
          cameraManager.registerTorchCallback(cb, handler)
        }.isSuccess
        if (registered) {
          val keepCallback = synchronized(lock) {
            if (suppressing && sessionToken == token && torchCallback == null) {
              torchCallback = cb
              true
            } else {
              false
            }
          }
          if (!keepCallback) {
            runCatching { cameraManager.unregisterTorchCallback(cb) }
          }
        }
      }

      if (!synchronized(lock) { suppressing && sessionToken == token }) return@post

      // Immediately extinguish any pulse already lit before callbacks/camera lock take over.
      flashCameras.forEach { id -> turnOffCamera(cameraManager, id) }

      // If user enabled optional camera-lock mode and granted CAMERA permission, hold an idle
      // CameraDevice handle so Android 14/15's FlashNotificationsController gets CAMERA_IN_USE.
      if (shouldLockCamera) {
        val primaryFlashCamera = flashCameras.first()
        openIdleCameraLock(cameraManager, primaryFlashCamera, token, handler)
      }

      // Schedule rapid initial suppression bursts to catch any in-flight OEM pulse.
      val burstDelaysMs = longArrayOf(60L, 160L, 320L)
      synchronized(lock) {
        if (suppressing && sessionToken == token) {
          burstDelaysMs.forEach { delayMs ->
            val r = Runnable { turnOffAllIfActive(cameraManager, flashCameras, token) }
            burstRunnables.add(r)
            handler.postDelayed(r, delayMs)
          }
        }
      }
    }
  }

  fun stopSuppressing() {
    val cameraManager = runCatching {
      context.getSystemService(CameraManager::class.java)
    }.getOrNull()
    val callbackToUnregister: CameraManager.TorchCallback?
    val cameraToClose: CameraDevice?
    val handler: Handler?
    synchronized(lock) {
      if (
        !suppressing &&
        torchCallback == null &&
        heldCameraDevice == null &&
        timeoutRunnable == null &&
        burstRunnables.isEmpty()
      ) {
        return
      }
      suppressing = false
      sessionToken += 1L
      handler = flashHandler
      handler?.let { cancelPendingRunnablesLocked(it) }
      callbackToUnregister = torchCallback
      torchCallback = null
      cameraToClose = heldCameraDevice
      heldCameraDevice = null
      attemptsByCamera.clear()
      lastAttemptMsByCamera.clear()
    }
    if (cameraToClose == null && (callbackToUnregister == null || cameraManager == null)) return
    val releaseWork = Runnable {
      if (cameraToClose != null) {
        runCatching { cameraToClose.close() }
      }
      if (callbackToUnregister != null && cameraManager != null) {
        runCatching { cameraManager.unregisterTorchCallback(callbackToUnregister) }
      }
    }
    if (handler != null) {
      handler.post(releaseWork)
    } else {
      releaseWork.run()
    }
  }

  private fun cancelPendingRunnablesLocked(handler: Handler) {
    timeoutRunnable?.let { handler.removeCallbacks(it) }
    timeoutRunnable = null
    burstRunnables.forEach { handler.removeCallbacks(it) }
    burstRunnables.clear()
  }

  @SuppressLint("MissingPermission")
  private fun openIdleCameraLock(
    cameraManager: CameraManager,
    cameraId: String,
    expectedToken: Long,
    handler: Handler,
  ) {
    runCatching {
      cameraManager.openCamera(
        cameraId,
        object : CameraDevice.StateCallback() {
          override fun onOpened(camera: CameraDevice) {
            val shouldKeep = synchronized(lock) {
              if (suppressing && sessionToken == expectedToken && heldCameraDevice == null) {
                heldCameraDevice = camera
                true
              } else {
                false
              }
            }
            if (!shouldKeep) {
              runCatching { camera.close() }
            }
          }

          override fun onDisconnected(camera: CameraDevice) {
            releaseCameraIfSame(camera)
          }

          override fun onError(camera: CameraDevice, error: Int) {
            releaseCameraIfSame(camera)
          }
        },
        handler,
      )
    }
  }

  private fun releaseCameraIfSame(camera: CameraDevice) {
    synchronized(lock) {
      if (heldCameraDevice === camera) {
        heldCameraDevice = null
      }
    }
    runCatching { camera.close() }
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
      // Runs directly on the dedicated urgent-priority flashHandler thread for minimal latency.
      turnOffCamera(cameraManager, cameraId)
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
