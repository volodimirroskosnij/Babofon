package com.babofon.app.core.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumberNormalizerTest {

  private val normalizer = PhoneNumberNormalizer()

  @Test
  fun normalizeToE164_handlesUkrainianLocalAndInternationalFormats() {
    assertEquals("+380671234567", normalizer.normalizeToE164("067 123 45 67", "UA"))
    assertEquals("+380501234567", normalizer.normalizeToE164("(050) 123-45-67", "UA"))
    assertEquals("+380991112233", normalizer.normalizeToE164("+380 99 111 22 33", "UA"))
    assertEquals("+380442223344", normalizer.normalizeToE164("0442223344", "UA"))
  }

  @Test
  fun normalizeToE164_handlesMultipleInternationalRegions() {
    assertEquals("+12125550199", normalizer.normalizeToE164("+1 (212) 555-0199", "UA"))
    assertEquals("+12125550199", normalizer.normalizeToE164("(212) 555-0199", "US"))
    assertEquals("+48501234567", normalizer.normalizeToE164("+48 501 234 567", "UA"))
    assertEquals("+4915123456789", normalizer.normalizeToE164("+49 151 23456789", "UA"))
  }

  @Test
  fun comparisonKey_matchesLocalAndE164AcrossFormattingVariants() {
    val localKey = normalizer.comparisonKey("067-123-45-67", "UA")
    val intlKey = normalizer.comparisonKey("+380671234567", "UA")
    val spacedKey = normalizer.comparisonKey("067 123 45 67", "UA")
    assertEquals(localKey, intlKey)
    assertEquals(localKey, spacedKey)
    assertEquals("671234567", localKey)
  }

  @Test
  fun blankAndWhitespaceNumbers_produceEmptyNormalization() {
    assertEquals("", normalizer.normalizeToE164("", "UA"))
    assertEquals("", normalizer.normalizeToE164("   ", "UA"))
    assertEquals("", normalizer.comparisonKey("", "UA"))
    assertEquals("", normalizer.comparisonKey("   ", "UA"))
    assertEquals("", normalizer.formatForDisplay("   ", "UA"))
  }

  @Test
  fun shortCodesAndUssdCodes_arePreservedCleanly() {
    assertEquals("*111#", normalizer.formatForDisplay("*111#", "UA"))
    assertEquals("*111#", normalizer.normalizeToE164("*111#", "UA"))
    assertEquals("*#06#", normalizer.formatForDisplay("*#06#", "UA"))
    assertEquals("#31#+380671234567", normalizer.formatForDisplay("#31#+380671234567", "UA"))
    assertEquals("101", normalizer.comparisonKey("101", "UA"))
    assertEquals("466", normalizer.comparisonKey("466", "UA"))
  }

  @Test
  fun alphanumericSenders_areCaseInsensitiveInComparisonKeyAndDoNotCollide() {
    assertEquals("Privat24", normalizer.formatForDisplay("Privat24", "UA"))
    assertEquals("НоваПошта", normalizer.formatForDisplay("НоваПошта", "UA"))
    assertEquals(
      normalizer.comparisonKey("Privat24", "UA"),
      normalizer.comparisonKey("privat24", "UA"),
    )
    assertNotEquals(
      normalizer.comparisonKey("Privat24", "UA"),
      normalizer.comparisonKey("Shop24", "UA"),
    )
  }

  @Test
  fun toT9Digits_mapsFullUkrainianCyrillicAndLatinAlphabets() {
    assertEquals("65362", normalizer.toT9Digits("Олена"))
    assertEquals("6262", normalizer.toT9Digits("Mama"))
    assertEquals("22233344455566677778889999", normalizer.toT9Digits("ABCDEFGHIJKLMNOPQRSTUVWXYZ"))
    assertEquals("22233344455566677778889999", normalizer.toT9Digits("abcdefghijklmnopqrstuvwxyz"))
    // Ukrainian-specific letters: Ґ(2), Є(3), І(4), Ї(4), Й(5)
    assertEquals("23445", normalizer.toT9Digits("ҐЄІЇЙ"))
    assertEquals("23445", normalizer.toT9Digits("ґєїій"))
    // Digits preserved, spaces/punctuation ignored (Cyrillic М=5, а=2)
    assertEquals("5252123", normalizer.toT9Digits("Мама - 123!"))
    assertEquals("", normalizer.toT9Digits("   ---   "))
  }

  @Test
  fun hasConflictingE164_handlesAllCombinations() {
    assertTrue(normalizer.hasConflictingE164("+12125550199", "+380125550199"))
    assertTrue(normalizer.hasConflictingE164("+380671234567", "+480671234567"))
    assertFalse(normalizer.hasConflictingE164("+380671234567", "+380671234567"))
    assertFalse(normalizer.hasConflictingE164("0671234567", "+380671234567"))
    assertFalse(normalizer.hasConflictingE164("+380671234567", "0671234567"))
    assertFalse(normalizer.hasConflictingE164("0671234567", "0671234567"))
    assertFalse(normalizer.hasConflictingE164("", "+380671234567"))
    assertFalse(normalizer.hasConflictingE164("", ""))
  }

  @Test
  fun analyze_matchesIndividualMethodsAndSurvivesCacheEviction() {
    val samples = (1000..1600).map { i -> "+38067${i}567" } + listOf(
      "067 123 45 67",
      "+380501112233",
      "Privat24",
      "*111#",
    )
    for (pass in 1..2) {
      samples.forEach { raw ->
        val analyzed = normalizer.analyze(raw, "UA")
        assertEquals("pass=$pass e164 for $raw", normalizer.normalizeToE164(raw, "UA"), analyzed.e164)
        assertEquals("pass=$pass key for $raw", normalizer.comparisonKey(raw, "UA"), analyzed.comparisonKey)
        assertEquals("pass=$pass formatted for $raw", normalizer.formatForDisplay(raw, "UA"), analyzed.formatted)
      }
    }
  }
}
