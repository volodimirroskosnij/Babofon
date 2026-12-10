package com.babofon.app.data.sms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsSenderClassifierTest {

  @Test
  fun isReadOnlySender_detectsAlphanumericSendersVsNumericNumbers() {
    assertTrue(SmsSenderClassifier.isReadOnlySender("Monobank"))
    assertTrue(SmsSenderClassifier.isReadOnlySender("NovaPoshta"))
    assertTrue(SmsSenderClassifier.isReadOnlySender(""))
    assertFalse(SmsSenderClassifier.isReadOnlySender("+380671234567"))
    assertFalse(SmsSenderClassifier.isReadOnlySender("0501234567"))
    assertFalse(SmsSenderClassifier.isReadOnlySender("466"))
  }
}
