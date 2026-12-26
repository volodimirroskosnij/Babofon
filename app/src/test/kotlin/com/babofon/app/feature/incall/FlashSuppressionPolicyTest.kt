package com.babofon.app.feature.incall

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashSuppressionPolicyTest {

  @Test
  fun shouldAttemptForceOff_allowsOnlyWhenSuppressingAndTorchOnWithinBudget() {
    assertTrue(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = true,
        torchEnabled = true,
        attemptsSoFar = 0,
        elapsedSinceLastAttemptMs = 0L,
      ),
    )
    assertFalse(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = false,
        torchEnabled = true,
        attemptsSoFar = 0,
        elapsedSinceLastAttemptMs = 1000L,
      ),
    )
    assertFalse(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = true,
        torchEnabled = false,
        attemptsSoFar = 0,
        elapsedSinceLastAttemptMs = 1000L,
      ),
    )
    assertFalse(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = false,
        torchEnabled = false,
        attemptsSoFar = 0,
        elapsedSinceLastAttemptMs = 1000L,
      ),
    )
  }

  @Test
  fun shouldAttemptForceOff_enforcesCooldownAndAttemptCapAcrossAllBudgetSteps() {
    for (attempt in 1 until FlashSuppressionPolicy.MAX_ATTEMPTS_PER_CAMERA) {
      assertFalse(
        "attempt=$attempt below cooldown",
        FlashSuppressionPolicy.shouldAttemptForceOff(
          isSuppressing = true,
          torchEnabled = true,
          attemptsSoFar = attempt,
          elapsedSinceLastAttemptMs = FlashSuppressionPolicy.MIN_RETRY_INTERVAL_MS - 1L,
        ),
      )
      assertTrue(
        "attempt=$attempt at cooldown",
        FlashSuppressionPolicy.shouldAttemptForceOff(
          isSuppressing = true,
          torchEnabled = true,
          attemptsSoFar = attempt,
          elapsedSinceLastAttemptMs = FlashSuppressionPolicy.MIN_RETRY_INTERVAL_MS,
        ),
      )
    }
    assertFalse(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = true,
        torchEnabled = true,
        attemptsSoFar = FlashSuppressionPolicy.MAX_ATTEMPTS_PER_CAMERA,
        elapsedSinceLastAttemptMs = 10_000L,
      ),
    )
    assertFalse(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = true,
        torchEnabled = true,
        attemptsSoFar = FlashSuppressionPolicy.MAX_ATTEMPTS_PER_CAMERA + 5,
        elapsedSinceLastAttemptMs = 999_999L,
      ),
    )
  }

  @Test
  fun shouldUseCameraLock_requiresBothUserOptInAndPermission() {
    assertFalse(FlashSuppressionPolicy.shouldUseCameraLock(cameraFlashBlockEnabled = false, hasCameraPermission = false))
    assertFalse(FlashSuppressionPolicy.shouldUseCameraLock(cameraFlashBlockEnabled = false, hasCameraPermission = true))
    assertFalse(FlashSuppressionPolicy.shouldUseCameraLock(cameraFlashBlockEnabled = true, hasCameraPermission = false))
    assertTrue(FlashSuppressionPolicy.shouldUseCameraLock(cameraFlashBlockEnabled = true, hasCameraPermission = true))
  }
}
