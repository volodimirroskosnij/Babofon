package com.babofon.app.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        "contactAccountFilterMode": null,
        "threadMeta": [
          { "address": "+380501234567", "isPinned": true, "isArchived": false, "preferredSimSlot": null }
        ]
      }
    """.trimIndent()

    val settings = BackupJsonCodec.decodeSettings(settingsJson)
    assertNull(settings.preferredAccountName)
    assertNull(settings.preferredAccountType)
    assertEquals(true, settings.hasAccountPref)
    assertNull(settings.contactAccountFilterMode)
    assertTrue(settings.contactAccountFilterKeys.isEmpty())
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
  fun encodeAndDecodeSettings_roundTripsAllFieldsIncludingContactAccountFilter() {
    val filterKeys = listOf(
      """{"t":"com.google","n":"main@gmail.com"}""",
      "local",
    )
    val payload = BackupSettingsPayload(
      themeMode = "DARK",
      defaultSim = "SIM_1",
      preferredAccountName = "main@gmail.com",
      preferredAccountType = "com.google",
      threadMeta = listOf(
        BackupThreadMeta("+380671234567", isPinned = true, isArchived = false, preferredSimSlot = 2),
        BackupThreadMeta("Monobank", isPinned = false, isArchived = true, preferredSimSlot = null),
      ),
      hasAccountPref = true,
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
      contactAccountFilterMode = "SELECTED",
      contactAccountFilterKeys = filterKeys,
    )
    val encoded = BackupJsonCodec.encodeSettings(payload)
    val decoded = BackupJsonCodec.decodeSettings(encoded)

    assertEquals("DARK", decoded.themeMode)
    assertEquals("SIM_1", decoded.defaultSim)
    assertEquals("main@gmail.com", decoded.preferredAccountName)
    assertEquals("com.google", decoded.preferredAccountType)
    assertTrue(decoded.hasAccountPref)
    assertEquals("UKRAINIAN", decoded.appLanguage)
    assertTrue(decoded.enlargedContactPhoto)
    assertEquals("new_year", decoded.themePackId)
    assertFalse(decoded.festiveBackgroundEnabled)
    assertTrue(decoded.snowfallEnabled)
    assertFalse(decoded.garlandEnabled)
    assertFalse(decoded.smsComposeWarningEnabled)
    assertTrue(decoded.silentUnknownCallersEnabled)
    assertTrue(decoded.cameraFlashBlockEnabled)
    assertEquals("""{"version":1,"incomingCall":{"showLabels":false}}""", decoded.screenLayoutsJson)
    assertEquals("SELECTED", decoded.contactAccountFilterMode)
    assertEquals(filterKeys, decoded.contactAccountFilterKeys)
    assertEquals(2, decoded.threadMeta.size)
    assertEquals(2, decoded.threadMeta[0].preferredSimSlot)
    assertTrue(decoded.threadMeta[1].isArchived)
  }

  @Test
  fun decodeSettings_handlesLegacyJsonAndDeduplicatesFilterKeysAndCapsThreadMeta() {
    val legacyJson = """{"themeMode":"LIGHT","defaultSim":"ASK","preferredAccountName":"a@b.com","preferredAccountType":"com.google"}"""
    val legacyDecoded = BackupJsonCodec.decodeSettings(legacyJson)
    assertTrue(legacyDecoded.hasAccountPref)
    assertNull(legacyDecoded.appLanguage)
    assertFalse(legacyDecoded.enlargedContactPhoto)
    assertTrue(legacyDecoded.festiveBackgroundEnabled)
    assertTrue(legacyDecoded.snowfallEnabled)
    assertTrue(legacyDecoded.garlandEnabled)
    assertTrue(legacyDecoded.smsComposeWarningEnabled)
    assertFalse(legacyDecoded.silentUnknownCallersEnabled)
    assertFalse(legacyDecoded.cameraFlashBlockEnabled)
    assertNull(legacyDecoded.screenLayoutsJson)
    assertNull(legacyDecoded.contactAccountFilterMode)
    assertTrue(legacyDecoded.contactAccountFilterKeys.isEmpty())

    val dirtyFilterJson = """
      {
        "themeMode": "SYSTEM",
        "contactAccountFilterMode": "ALL",
        "contactAccountFilterKeys": ["local", "  ", "local", "k2"],
        "threadMeta": [
          "bad-entry",
          { "address": "a1", "isPinned": true, "isArchived": false },
          { "address": "a2", "isPinned": false, "isArchived": true },
          { "address": "a3", "isPinned": false, "isArchived": false }
        ]
      }
    """.trimIndent()
    val bounded = BackupJsonCodec.decodeSettings(dirtyFilterJson, maxThreadMeta = 2)
    assertEquals("ALL", bounded.contactAccountFilterMode)
    assertEquals(listOf("local", "k2"), bounded.contactAccountFilterKeys)
    assertEquals(1, bounded.threadMeta.size)
    assertEquals("a1", bounded.threadMeta[0].address)
  }

  @Test
  fun encodeAndDecodeSmsCallsAndBlocklist_roundTripAndEnforceLimits() {
    val smsItems = listOf(
      BackupSmsEntry("+380671234567", "Привіт!", 1700000000000L, type = 1, read = 0, status = -1, simSlot = 1),
      BackupSmsEntry("+380501112233", "OK", 1700000005000L, type = 2, read = 1, status = 0, simSlot = null),
    )
    val smsDecoded = BackupJsonCodec.decodeSms(BackupJsonCodec.encodeSms(smsItems))
    assertEquals(smsItems, smsDecoded)
    assertEquals(1, BackupJsonCodec.decodeSms(BackupJsonCodec.encodeSms(smsItems), maxItems = 1).size)

    val callItems = listOf(
      BackupCallEntry("+380671234567", presentation = 1, date = 1700000010000L, duration = 45L, type = 1, cachedName = "Олена", simSlot = 2),
      BackupCallEntry("", presentation = 2, date = 1700000020000L, duration = 0L, type = 3, cachedName = null, simSlot = null),
    )
    val callsDecoded = BackupJsonCodec.decodeCalls(BackupJsonCodec.encodeCalls(callItems))
    assertEquals(callItems, callsDecoded)
    assertEquals(1, BackupJsonCodec.decodeCalls(BackupJsonCodec.encodeCalls(callItems), maxItems = 1).size)

    val blockJson = BackupJsonCodec.encodeBlocklist(listOf("+380671234567", "   ", "SpamBank"))
    assertEquals(listOf("+380671234567", "SpamBank"), BackupJsonCodec.decodeBlocklist(blockJson))
    assertEquals(listOf("+380671234567"), BackupJsonCodec.decodeBlocklist(blockJson, maxItems = 1))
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
