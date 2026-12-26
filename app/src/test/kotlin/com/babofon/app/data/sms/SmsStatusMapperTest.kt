package com.babofon.app.data.sms

import org.junit.Assert.assertEquals
import org.junit.Test

class SmsStatusMapperTest {

  @Test
  fun mapDeliveryStatus_coversFullTelephonySmsTypeAndStatusMatrix() {
    // Telephony.Sms constants: INBOX=1, SENT=2, DRAFT=3, OUTBOX=4, FAILED=5, QUEUED=6
    // Status: NONE=-1, COMPLETE=0, PENDING=32, FAILED=64
    assertEquals(SmsDeliveryStatus.INCOMING, SmsStatusMapper.mapDeliveryStatus(1, -1))
    assertEquals(SmsDeliveryStatus.INCOMING, SmsStatusMapper.mapDeliveryStatus(1, 0))
    assertEquals(SmsDeliveryStatus.INCOMING, SmsStatusMapper.mapDeliveryStatus(1, 64))

    assertEquals(SmsDeliveryStatus.SENDING, SmsStatusMapper.mapDeliveryStatus(4, -1))
    assertEquals(SmsDeliveryStatus.SENDING, SmsStatusMapper.mapDeliveryStatus(4, 32))
    assertEquals(SmsDeliveryStatus.SENDING, SmsStatusMapper.mapDeliveryStatus(6, -1))

    assertEquals(SmsDeliveryStatus.SENT, SmsStatusMapper.mapDeliveryStatus(2, -1))
    assertEquals(SmsDeliveryStatus.SENT, SmsStatusMapper.mapDeliveryStatus(2, 32))
    assertEquals(SmsDeliveryStatus.DELIVERED, SmsStatusMapper.mapDeliveryStatus(2, 0))
    assertEquals(SmsDeliveryStatus.FAILED, SmsStatusMapper.mapDeliveryStatus(2, 64))
    assertEquals(SmsDeliveryStatus.FAILED, SmsStatusMapper.mapDeliveryStatus(2, 128))

    assertEquals(SmsDeliveryStatus.FAILED, SmsStatusMapper.mapDeliveryStatus(5, -1))
    assertEquals(SmsDeliveryStatus.FAILED, SmsStatusMapper.mapDeliveryStatus(5, 64))

    // Draft maps to SENDING; unknown types fall back to SENT
    assertEquals(SmsDeliveryStatus.SENDING, SmsStatusMapper.mapDeliveryStatus(3, -1))
    assertEquals(SmsDeliveryStatus.SENT, SmsStatusMapper.mapDeliveryStatus(99, -1))
  }
}
