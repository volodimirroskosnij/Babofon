package com.babofon.app.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupJsonCodecTest {

  @Test
  fun decodeExplicitNullFields_producesKotlinNullInsteadOfZeroOrStringNull() {
    val settingsJson = """
      {
        "themeMode": "SYSTEM",
        "defaultSim": "ASK",
        "preferredAccountName": null,
        "preferredAccountType": null,
        "hasAccountPref": true,
        "threadMeta": [
          { "address": "+380501234567", "isPinned": true, "isArchived": false, "preferredSimSlot": null }
        ]
      }
    """.trimIndent()

    val settings = BackupJsonCodec.decodeSettings(settingsJson)
    assertNull(settings.preferredAccountName)
    assertNull(settings.preferredAccountType)
    assertEquals(true, settings.hasAccountPref)
    assertNull(settings.threadMeta.first().preferredSimSlot)

    val smsJson = """
      [
        { "address": "+380501234567", "body": "Hi", "date": 1000, "type": 1, "read": 1, "status": -1, "simSlot": null }
      ]
    """.trimIndent()
    val sms = BackupJsonCodec.decodeSms(smsJson)
    assertNull(sms.first().simSlot)

    val callsJson = """
      [
        { "number": "+380501234567", "presentation": 1, "date": 2000, "duration": 10, "type": 1, "cachedName": null, "simSlot": null }
      ]
    """.trimIndent()
    val calls = BackupJsonCodec.decodeCalls(callsJson)
    assertNull(calls.first().cachedName)
    assertNull(calls.first().simSlot)
  }

  @Test
  fun encodeAndDecodeSettings_preservesAppLanguageAndHandlesMissingField() {
    val payload = BackupSettingsPayload(
      themeMode = "DARK",
      defaultSim = "SIM_1",
      preferredAccountName = null,
      preferredAccountType = null,
      threadMeta = emptyList(),
      hasAccountPref = false,
      appLanguage = "UKRAINIAN",
      enlargedContactPhoto = true,
      themePackId = "new_year",
      festiveBackgroundEnabled = false,
      snowfallEnabled = true,
      garlandEnabled = false,
      smsComposeWarningEnabled = false,
      silentUnknownCallersEnabled = true,
      cameraFlashBlockEnabled = true,
      screenLayoutsJson = """{"version":1,"incomingCall":{"showLabels":false}}""",
    )
    val encoded = BackupJsonCodec.encodeSettings(payload)
    val decoded = BackupJsonCodec.decodeSettings(encoded)
    assertEquals("UKRAINIAN", decoded.appLanguage)
    assertEquals(true, decoded.enlargedContactPhoto)
    assertEquals("new_year", decoded.themePackId)
    assertEquals(false, decoded.festiveBackgroundEnabled)
    assertEquals(true, decoded.snowfallEnabled)
    assertEquals(false, decoded.garlandEnabled)
    assertEquals(false, decoded.smsComposeWarningEnabled)
    assertEquals(true, decoded.silentUnknownCallersEnabled)
    assertEquals(true, decoded.cameraFlashBlockEnabled)
    assertEquals("""{"version":1,"incomingCall":{"showLabels":false}}""", decoded.screenLayoutsJson)

    val legacyJson = """{"themeMode":"LIGHT","defaultSim":"ASK"}"""
    val legacyDecoded = BackupJsonCodec.decodeSettings(legacyJson)
    assertNull(legacyDecoded.appLanguage)
    assertEquals(false, legacyDecoded.enlargedContactPhoto)
    assertEquals(true, legacyDecoded.festiveBackgroundEnabled)
    assertEquals(true, legacyDecoded.snowfallEnabled)
    assertEquals(true, legacyDecoded.garlandEnabled)
    assertEquals(true, legacyDecoded.smsComposeWarningEnabled)
    assertEquals(false, legacyDecoded.silentUnknownCallersEnabled)
    assertEquals(false, legacyDecoded.cameraFlashBlockEnabled)
    assertNull(legacyDecoded.screenLayoutsJson)
  }

  @Test
  fun decodeCollections_skipsMalformedElementsWithoutDroppingValidEntries() {
    val smsJson = """
      [
        "corrupt-entry",
        { "address": "+380501234567", "body": "Valid", "date": 1000, "type": 1, "read": 1, "status": -1 }
      ]
    """.trimIndent()
    val sms = BackupJsonCodec.decodeSms(smsJson)
    assertEquals(1, sms.size)
    assertEquals("Valid", sms.first().body)

    val callsJson = """
      [
        null,
        { "number": "+380501234567", "presentation": 1, "date": 2000, "duration": 15, "type": 2 }
      ]
    """.trimIndent()
    val calls = BackupJsonCodec.decodeCalls(callsJson)
    assertEquals(1, calls.size)
    assertEquals(15L, calls.first().duration)
  }
}
