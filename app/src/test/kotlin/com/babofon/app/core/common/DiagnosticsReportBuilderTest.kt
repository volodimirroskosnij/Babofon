package com.babofon.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsReportBuilderTest {

  private fun baseSnapshot(
    powerButtonEndsCallBehavior: Int = 1,
    batteryUnrestricted: Boolean = true,
    contactAccountFilterLabel: String = "NONE",
    answerLeftOfDecline: Boolean = false,
    ignoreButtonVisible: Boolean = true,
    showIncomingLabels: Boolean = true,
    recentErrors: List<String> = emptyList(),
  ) = DiagnosticsSnapshot(
    appVersionName = "0.5.2",
    appVersionCode = 502L,
    deviceManufacturer = "Google",
    deviceModel = "Pixel 9",
    androidRelease = "16",
    androidSdkInt = 36,
    isDefaultDialer = true,
    isDefaultSms = false,
    hasCallPermission = true,
    hasContactsPermission = true,
    hasCallLogPermission = true,
    hasSmsPermission = true,
    hasNotificationPermission = true,
    hasCameraPermission = false,
    powerButtonEndsCallBehavior = powerButtonEndsCallBehavior,
    batteryUnrestricted = batteryUnrestricted,
    silentUnknownCallersEnabled = true,
    cameraFlashBlockEnabled = false,
    enlargedContactPhoto = true,
    themePackId = "new_year",
    contactAccountFilterLabel = contactAccountFilterLabel,
    answerLeftOfDecline = answerLeftOfDecline,
    ignoreButtonVisible = ignoreButtonVisible,
    showIncomingLabels = showIncomingLabels,
    recentErrors = recentErrors,
  )

  @Test
  fun formatReport_includesKeySystemStateAndEventsWithoutPersonalData() {
    DiagnosticsReportBuilder.recordNonFatalEvent("UpdateCheck", "HTTP_403")
    val report = DiagnosticsReportBuilder.formatReport(
      baseSnapshot(
        powerButtonEndsCallBehavior = 2,
        contactAccountFilterLabel = "CUSTOM(1)",
        recentErrors = DiagnosticsReportBuilder.recentEventsSnapshot(),
      ),
    )

    assertTrue(report.contains("v0.5.2 (code 502)"))
    assertTrue(report.contains("Google Pixel 9"))
    assertTrue(report.contains("API 36"))
    assertTrue(report.contains("dialer=YES, sms=NO"))
    assertTrue(report.contains("END_CALL (2)"))
    assertTrue(report.contains("BatteryUnrestricted=YES"))
    assertTrue(report.contains("accounts=CUSTOM(1)"))
    assertTrue(report.contains("DECLINE_LEFT"))
    assertTrue(report.contains("UpdateCheck: HTTP_403"))
    assertFalse("Report must never contain email addresses", report.contains("@"))
  }

  @Test
  fun formatReport_coversAllPowerBatteryAccountAndIncomingUiVariants() {
    val screenOff = DiagnosticsReportBuilder.formatReport(
      baseSnapshot(
        powerButtonEndsCallBehavior = 1,
        batteryUnrestricted = false,
        contactAccountFilterLabel = "NONE",
        answerLeftOfDecline = true,
        ignoreButtonVisible = false,
        showIncomingLabels = false,
        recentErrors = emptyList(),
      ),
    )
    assertTrue(screenOff.contains("SCREEN_OFF_ONLY (1)"))
    assertTrue(screenOff.contains("BatteryUnrestricted=NO"))
    assertTrue(screenOff.contains("accounts=NONE"))
    assertTrue(screenOff.contains("order=ANSWER_LEFT"))
    assertTrue(screenOff.contains("ignoreVisible=NO"))
    assertTrue(screenOff.contains("labels=NO"))
    assertTrue(screenOff.contains("RecentEvents: none"))

    val unknownPower = DiagnosticsReportBuilder.formatReport(
      baseSnapshot(
        powerButtonEndsCallBehavior = -1,
        batteryUnrestricted = true,
        contactAccountFilterLabel = "ALL",
      ),
    )
    assertTrue(unknownPower.contains("UNKNOWN (-1)"))
    assertTrue(unknownPower.contains("accounts=ALL"))
  }

  @Test
  fun sanitizeErrorCode_stripsNetworkDetailsAndMapsAllCategoriesAccurately() {
    assertEquals("HTTP_403", DiagnosticsReportBuilder.sanitizeErrorCode("HTTP 403 rate limit"))
    assertEquals("HTTP_404", DiagnosticsReportBuilder.sanitizeErrorCode("HTTP 404 Not Found"))
    assertEquals("HTTP_503", DiagnosticsReportBuilder.sanitizeErrorCode("HTTP 503"))
    assertEquals("DNS_OR_OFFLINE", DiagnosticsReportBuilder.sanitizeErrorCode("Unable to resolve host 10.0.0.5"))
    assertEquals("DNS_OR_OFFLINE", DiagnosticsReportBuilder.sanitizeErrorCode("UnknownHostException"))
    assertEquals("TIMEOUT", DiagnosticsReportBuilder.sanitizeErrorCode("Read timed out from 192.168.1.1"))
    assertEquals("TLS_ERROR", DiagnosticsReportBuilder.sanitizeErrorCode("SSLHandshakeException invalid cert"))
    assertEquals("NETWORK_ERROR", DiagnosticsReportBuilder.sanitizeErrorCode("Connection reset by peer"))
    assertEquals("CHECKSUM_MISMATCH", DiagnosticsReportBuilder.sanitizeErrorCode("APK SHA-256 verification failed"))
    assertEquals("SIGNATURE_MISMATCH", DiagnosticsReportBuilder.sanitizeErrorCode("APK signing certificate mismatch"))
    assertEquals("SIZE_LIMIT", DiagnosticsReportBuilder.sanitizeErrorCode("APK exceeds safe size limit"))
    assertEquals("INVALID_METADATA", DiagnosticsReportBuilder.sanitizeErrorCode("Invalid release metadata from GitHub"))
    assertEquals("OPERATION_FAILED", DiagnosticsReportBuilder.sanitizeErrorCode("proxy 192.168.0.10 rejected"))
    assertEquals("UNKNOWN_ERROR", DiagnosticsReportBuilder.sanitizeErrorCode(""))
    assertEquals("UNKNOWN_ERROR", DiagnosticsReportBuilder.sanitizeErrorCode(null))
  }

  @Test
  fun recordNonFatalEvent_stripsControlCharsAndCapsRingBuffer() {
    for (i in 1..15) {
      DiagnosticsReportBuilder.recordNonFatalEvent("Tag$i", "CODE_$i")
    }
    val events = DiagnosticsReportBuilder.recentEventsSnapshot()
    assertEquals(10, events.size)
    assertEquals("Tag15: CODE_15", events.last())
    assertFalse(events.any { it.contains("Tag1: CODE_1") })

    DiagnosticsReportBuilder.recordNonFatalEvent("Test\nInject", "CODE\r\nFAKE_LINE")
    val last = DiagnosticsReportBuilder.recentEventsSnapshot().last()
    assertFalse(last.contains('\n'))
    assertFalse(last.contains('\r'))
    assertEquals("Test Inject: CODE FAKE_LINE", last)
  }
}
