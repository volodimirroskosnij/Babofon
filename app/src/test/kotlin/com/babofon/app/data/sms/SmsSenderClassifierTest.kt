package com.babofon.app.data.sms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsSenderClassifierTest {

  @Test
  fun isReadOnlySender_detectsAlphanumericBlankAndSymbolSendersVsDialableNumbers() {
    // Alphanumeric & empty senders are read-only
    assertTrue(SmsSenderClassifier.isReadOnlySender("Monobank"))
    assertTrue(SmsSenderClassifier.isReadOnlySender("NovaPoshta"))
    assertTrue(SmsSenderClassifier.isReadOnlySender("НоваПошта"))
    assertTrue(SmsSenderClassifier.isReadOnlySender("Privat24"))
    assertTrue(SmsSenderClassifier.isReadOnlySender("24Bank"))
    assertTrue(SmsSenderClassifier.isReadOnlySender(""))
    assertTrue(SmsSenderClassifier.isReadOnlySender("   "))
    assertTrue(SmsSenderClassifier.isReadOnlySender("---"))

    // Numeric & formatted dialable numbers allow replies
    assertFalse(SmsSenderClassifier.isReadOnlySender("+380671234567"))
    assertFalse(SmsSenderClassifier.isReadOnlySender("+380 (67) 123-45-67"))
    assertFalse(SmsSenderClassifier.isReadOnlySender("0501234567"))
    assertFalse(SmsSenderClassifier.isReadOnlySender("466"))
    assertFalse(SmsSenderClassifier.isReadOnlySender("101"))
    assertFalse(SmsSenderClassifier.isReadOnlySender("*111#"))
  }
}
