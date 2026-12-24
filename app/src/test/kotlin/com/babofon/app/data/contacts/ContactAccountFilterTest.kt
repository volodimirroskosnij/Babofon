package com.babofon.app.data.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactAccountFilterTest {

  @Test
  fun keyOfAndParseKey_roundTripGoogleLocalAndSpecialCharacters() {
    val localKey = ContactAccountFilterCodec.keyOf(null, null)
    assertEquals(ContactAccountFilterCodec.LOCAL_KEY, localKey)
    assertEquals(ContactAccountFilterCodec.LOCAL_KEY, ContactAccountFilterCodec.keyOf("  ", ""))
    val parsedLocal = ContactAccountFilterCodec.parseKey(localKey)
    assertNull(parsedLocal?.accountName)
    assertNull(parsedLocal?.accountType)

    val gmailKey = ContactAccountFilterCodec.keyOf("main@gmail.com", "com.google")
    val otherKey = ContactAccountFilterCodec.keyOf("test@gmail.com", "com.google")
    assertNotEquals(gmailKey, otherKey)
    val parsedGmail = ContactAccountFilterCodec.parseKey(gmailKey)
    assertEquals("main@gmail.com", parsedGmail?.accountName)
    assertEquals("com.google", parsedGmail?.accountType)

    val weirdKey = ContactAccountFilterCodec.keyOf("a|b\"c", "org.example|type")
    val parsedWeird = ContactAccountFilterCodec.parseKey(weirdKey)
    assertEquals("a|b\"c", parsedWeird?.accountName)
    assertEquals("org.example|type", parsedWeird?.accountType)
  }

  @Test
  fun matches_handlesAllModeAndMultiSelect() {
    val mainKey = ContactAccountFilterCodec.keyOf("main@gmail.com", "com.google")
    val localKey = ContactAccountFilterCodec.keyOf(null, null)

    // Empty filter => All accounts allowed
    assertTrue(ContactAccountFilterCodec.matches(emptySet(), "test@gmail.com", "com.google"))
    assertTrue(ContactAccountFilterCodec.matches(emptySet(), null, null))

    // Single email selected => excludes other Gmail and Device
    val onlyMain = setOf(mainKey)
    assertTrue(ContactAccountFilterCodec.matches(onlyMain, "main@gmail.com", "com.google"))
    assertFalse(ContactAccountFilterCodec.matches(onlyMain, "test@gmail.com", "com.google"))
    assertFalse(ContactAccountFilterCodec.matches(onlyMain, null, null))

    // Multi-select (Google + Device)
    val multi = setOf(mainKey, localKey)
    assertTrue(ContactAccountFilterCodec.matches(multi, "main@gmail.com", "com.google"))
    assertTrue(ContactAccountFilterCodec.matches(multi, null, null))
    assertFalse(ContactAccountFilterCodec.matches(multi, "test@gmail.com", "com.google"))
  }

  @Test
  fun toggleKey_transitionsCleanlyBetweenAllSingleAndMultiSelect() {
    val k1 = ContactAccountFilterCodec.keyOf("one@gmail.com", "com.google")
    val k2 = ContactAccountFilterCodec.keyOf("two@gmail.com", "com.google")

    // From All -> single selected
    val s1 = ContactAccountFilterCodec.toggleKey(emptySet(), k1)
    assertEquals(setOf(k1), s1)

    // Add second account
    val s2 = ContactAccountFilterCodec.toggleKey(s1, k2)
    assertEquals(setOf(k1, k2), s2)

    // Remove first account -> only second remains
    val s3 = ContactAccountFilterCodec.toggleKey(s2, k1)
    assertEquals(setOf(k2), s3)

    // Remove last account -> reverts to All (emptySet)
    val s4 = ContactAccountFilterCodec.toggleKey(s3, k2)
    assertTrue(s4.isEmpty())
  }

  @Test
  fun canonicalFingerprint_isOrderIndependentAndCategorySortingPrioritizesGoogle() {
    val k1 = ContactAccountFilterCodec.keyOf("a@gmail.com", "com.google")
    val k2 = ContactAccountFilterCodec.keyOf("b@gmail.com", "com.google")
    assertEquals("ALL", ContactAccountFilterCodec.canonicalFingerprint(emptySet()))
    assertEquals(
      ContactAccountFilterCodec.canonicalFingerprint(setOf(k1, k2)),
      ContactAccountFilterCodec.canonicalFingerprint(setOf(k2, k1)),
    )

    assertTrue(
      ContactAccountFilterCodec.accountCategoryPriority("com.google") <
        ContactAccountFilterCodec.accountCategoryPriority(null),
    )
    assertTrue(
      ContactAccountFilterCodec.accountCategoryPriority(null) <
        ContactAccountFilterCodec.accountCategoryPriority("com.android.sim"),
    )
    assertTrue(
      ContactAccountFilterCodec.accountCategoryPriority("com.android.sim") <
        ContactAccountFilterCodec.accountCategoryPriority("com.whatsapp"),
    )
  }
}
