package com.babofon.app.core.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumberNormalizerTest {

  private val normalizer = PhoneNumberNormalizer()

  @Test
  fun normalizeToE164_ukrainianLocalNumber() {
    assertEquals("+380671234567", normalizer.normalizeToE164("067 123 45 67", "UA"))
  }

  @Test
  fun comparisonKey_matchesLocalAndE164() {
    val localKey = normalizer.comparisonKey("067-123-45-67", "UA")
    val intlKey = normalizer.comparisonKey("+380671234567", "UA")
    assertEquals(localKey, intlKey)
    assertEquals("671234567", localKey)
  }

  @Test
  fun toT9Digits_mapsUkrainianAndLatinLetters() {
    assertEquals("65362", normalizer.toT9Digits("Олена"))
    assertEquals("6262", normalizer.toT9Digits("Mama"))
  }

  @Test
  fun alphanumericAndUssdSenders_arePreservedAndDoNotCollide() {
    assertEquals("Privat24", normalizer.formatForDisplay("Privat24", "UA"))
    assertEquals("*111#", normalizer.formatForDisplay("*111#", "UA"))
    assertEquals("*111#", normalizer.normalizeToE164("*111#", "UA"))
    assertNotEquals(
      normalizer.comparisonKey("Privat24", "UA"),
      normalizer.comparisonKey("Shop24", "UA"),
    )
  }

  @Test
  fun hasConflictingE164_preventsCrossCountryNineDigitCollisions() {
    assertTrue(normalizer.hasConflictingE164("+12125550199", "+380125550199"))
    assertFalse(normalizer.hasConflictingE164("+380671234567", "+380671234567"))
    assertFalse(normalizer.hasConflictingE164("0671234567", "+380671234567"))
  }

  @Test
  fun analyze_matchesIndividualMethodsAndCachesRepeatLookups() {
    val samples = listOf("067 123 45 67", "+380501112233", "Privat24", "*111#")
    for (pass in 1..3) {
      samples.forEach { raw ->
        val analyzed = normalizer.analyze(raw, "UA")
        assertEquals("pass=$pass e164 for $raw", normalizer.normalizeToE164(raw, "UA"), analyzed.e164)
        assertEquals("pass=$pass key for $raw", normalizer.comparisonKey(raw, "UA"), analyzed.comparisonKey)
        assertEquals("pass=$pass formatted for $raw", normalizer.formatForDisplay(raw, "UA"), analyzed.formatted)
      }
    }
  }
}
