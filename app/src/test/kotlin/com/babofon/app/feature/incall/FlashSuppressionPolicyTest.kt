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
  }

  @Test
  fun shouldAttemptForceOff_enforcesCooldownAndAttemptCap() {
    assertFalse(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = true,
        torchEnabled = true,
        attemptsSoFar = 1,
        elapsedSinceLastAttemptMs = FlashSuppressionPolicy.MIN_RETRY_INTERVAL_MS - 1L,
      ),
    )
    assertTrue(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = true,
        torchEnabled = true,
        attemptsSoFar = 1,
        elapsedSinceLastAttemptMs = FlashSuppressionPolicy.MIN_RETRY_INTERVAL_MS,
      ),
    )
    assertFalse(
      FlashSuppressionPolicy.shouldAttemptForceOff(
        isSuppressing = true,
        torchEnabled = true,
        attemptsSoFar = FlashSuppressionPolicy.MAX_ATTEMPTS_PER_CAMERA,
        elapsedSinceLastAttemptMs = 10_000L,
      ),
    )
  }
}
