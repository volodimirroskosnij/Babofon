package com.babofon.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsReportBuilderTest {

  @Test
  fun formatReport_includesKeySystemStateAndEventsWithoutPersonalData() {
    DiagnosticsReportBuilder.recordNonFatalEvent("UpdateCheck", "HTTP_403")
    val snapshot = DiagnosticsSnapshot(
      appVersionName = "0.5.2",
      appVersionCode = 502L,
      deviceManufacturer = "Google",
      deviceModel = "Pixel 9",
      androidRelease = "16",
      androidSdkInt = 36,
      isDefaultDialer = true,
      isDefaultSms = true,
      hasCallPermission = true,
      hasContactsPermission = true,
      hasCallLogPermission = true,
      hasSmsPermission = true,
      hasNotificationPermission = true,
      hasCameraPermission = false,
      powerButtonEndsCallBehavior = 2,
      batteryUnrestricted = true,
      silentUnknownCallersEnabled = true,
      cameraFlashBlockEnabled = false,
      enlargedContactPhoto = true,
      themePackId = "new_year",
      contactAccountFilterCount = 1,
      answerLeftOfDecline = false,
      ignoreButtonVisible = true,
      showIncomingLabels = true,
      recentErrors = DiagnosticsReportBuilder.recentEventsSnapshot(),
    )

    val report = DiagnosticsReportBuilder.formatReport(snapshot)
    assertTrue(report.contains("v0.5.2 (code 502)"))
    assertTrue(report.contains("Google Pixel 9"))
    assertTrue(report.contains("API 36"))
    assertTrue(report.contains("END_CALL (2)"))
    assertTrue(report.contains("BatteryUnrestricted=YES"))
    assertTrue(report.contains("accounts=CUSTOM(1)"))
    assertTrue(report.contains("DECLINE_LEFT"))
    assertTrue(report.contains("UpdateCheck: HTTP_403"))
  }

  @Test
  fun sanitizeErrorCode_stripsNetworkDetailsAndControlChars() {
    assertEquals("HTTP_403", DiagnosticsReportBuilder.sanitizeErrorCode("HTTP 403 rate limit"))
    assertEquals("DNS_OR_OFFLINE", DiagnosticsReportBuilder.sanitizeErrorCode("Unable to resolve host 10.0.0.5"))
    assertEquals("TIMEOUT", DiagnosticsReportBuilder.sanitizeErrorCode("Read timed out from 192.168.1.1"))
    assertEquals("OPERATION_FAILED", DiagnosticsReportBuilder.sanitizeErrorCode("proxy 192.168.0.10 rejected"))

    DiagnosticsReportBuilder.recordNonFatalEvent("Test\nInject", "CODE\r\nFAKE_LINE")
    val last = DiagnosticsReportBuilder.recentEventsSnapshot().last()
    assertFalse(last.contains('\n'))
    assertFalse(last.contains('\r'))
    assertEquals("Test Inject: CODE FAKE_LINE", last)
  }
}
