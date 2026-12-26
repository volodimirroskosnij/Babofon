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

    val weirdKey = ContactAccountFilterCodec.keyOf("a|b\"c\\d", "org.example|type")
    val parsedWeird = ContactAccountFilterCodec.parseKey(weirdKey)
    assertEquals("a|b\"c\\d", parsedWeird?.accountName)
    assertEquals("org.example|type", parsedWeird?.accountType)

    // Invalid / blank keys return null cleanly
    assertNull(ContactAccountFilterCodec.parseKey(""))
    assertNull(ContactAccountFilterCodec.parseKey("   "))
    assertNull(ContactAccountFilterCodec.parseKey("{not-valid-json"))
    val emptyObjParsed = ContactAccountFilterCodec.parseKey("{}")
    assertNull(emptyObjParsed?.accountName)
    assertNull(emptyObjParsed?.accountType)
  }

  @Test
  fun defaultFilterIsNoneAndMatchesHandlesNoneSelectedAndAll() {
    val mainKey = ContactAccountFilterCodec.keyOf("main@gmail.com", "com.google")
    val localKey = ContactAccountFilterCodec.keyOf(null, null)

    // Default None => nothing matches
    val defaultFilter = ContactAccountFilter()
    assertTrue(defaultFilter.isNone)
    assertTrue(defaultFilter.isFiltered)
    assertFalse(defaultFilter.matches("main@gmail.com", "com.google"))
    assertFalse(defaultFilter.matches(null, null))
    assertEquals("NONE", defaultFilter.canonicalFingerprint())
    assertEquals("NONE", defaultFilter.diagnosticsLabel())

    // Explicit All => everything matches
    assertTrue(ContactAccountFilter.All.isAll)
    assertFalse(ContactAccountFilter.All.isFiltered)
    assertTrue(ContactAccountFilter.All.matches("test@gmail.com", "com.google"))
    assertTrue(ContactAccountFilter.All.matches(null, null))
    assertEquals("ALL", ContactAccountFilter.All.diagnosticsLabel())

    // Blank-only selected keys collapse to None
    assertEquals(ContactAccountFilter.None, ContactAccountFilter.selected(setOf("", "   ")))

    // Selected single email => excludes other Gmail and Device
    val onlyMain = ContactAccountFilter.selected(setOf(mainKey))
    assertTrue(onlyMain.matches("main@gmail.com", "com.google"))
    assertFalse(onlyMain.matches("test@gmail.com", "com.google"))
    assertFalse(onlyMain.matches(null, null))
    assertEquals("CUSTOM(1)", onlyMain.diagnosticsLabel())

    // Multi-select (Google + Device)
    val multi = ContactAccountFilter.selected(setOf(mainKey, localKey))
    assertTrue(multi.matches("main@gmail.com", "com.google"))
    assertTrue(multi.matches(null, null))
    assertFalse(multi.matches("test@gmail.com", "com.google"))
    assertEquals("CUSTOM(2)", multi.diagnosticsLabel())
  }

  @Test
  fun includingAccount_keepsCreatedOrRestoredContactsVisible() {
    val mainKey = ContactAccountFilterCodec.keyOf("main@gmail.com", "com.google")
    val workKey = ContactAccountFilterCodec.keyOf("work@gmail.com", "com.google")

    // From None -> turns into SELECTED(main)
    val fromNone = ContactAccountFilter.None.includingAccount("main@gmail.com", "com.google")
    assertEquals(ContactAccountFilter.selected(setOf(mainKey)), fromNone)
    assertTrue(fromNone.matches("main@gmail.com", "com.google"))

    // From SELECTED(main) -> adding work produces SELECTED(main, work)
    val addedWork = fromNone.includingAccount("work@gmail.com", "com.google")
    assertEquals(ContactAccountFilter.selected(setOf(mainKey, workKey)), addedWork)

    // Adding already-matched account is a no-op
    assertEquals(addedWork, addedWork.includingAccount("main@gmail.com", "com.google"))

    // From ALL -> remains ALL
    assertEquals(ContactAccountFilter.All, ContactAccountFilter.All.includingAccount("main@gmail.com", "com.google"))

    // Including local device account from NONE
    val localOnly = ContactAccountFilter.None.includingAccount(null, null)
    assertTrue(localOnly.matches(null, null))
    assertFalse(localOnly.matches("main@gmail.com", "com.google"))
  }

  @Test
  fun toggleAccount_transitionsCleanlyBetweenNoneSelectedAndAll() {
    val k1 = ContactAccountFilterCodec.keyOf("one@gmail.com", "com.google")
    val k2 = ContactAccountFilterCodec.keyOf("two@gmail.com", "com.google")
    val allKnown = setOf(k1, k2)

    // Blank key is ignored
    assertEquals(ContactAccountFilter.None, ContactAccountFilterCodec.toggleAccount(ContactAccountFilter.None, "  ", allKnown))

    // From None -> single selected
    val s1 = ContactAccountFilterCodec.toggleAccount(ContactAccountFilter.None, k1, allKnown)
    assertEquals(ContactAccountFilter.selected(setOf(k1)), s1)

    // Add second account
    val s2 = ContactAccountFilterCodec.toggleAccount(s1, k2, allKnown)
    assertEquals(ContactAccountFilter.selected(setOf(k1, k2)), s2)

    // Remove first account -> only second remains
    val s3 = ContactAccountFilterCodec.toggleAccount(s2, k1, allKnown)
    assertEquals(ContactAccountFilter.selected(setOf(k2)), s3)

    // Remove last account -> reverts to None (NOT All!)
    val s4 = ContactAccountFilterCodec.toggleAccount(s3, k2, allKnown)
    assertEquals(ContactAccountFilter.None, s4)

    // From All -> unchecking k1 keeps only k2
    val fromAll = ContactAccountFilterCodec.toggleAccount(ContactAccountFilter.All, k1, allKnown)
    assertEquals(ContactAccountFilter.selected(setOf(k2)), fromAll)

    // From All when only 1 account exists -> unchecking it returns None
    val fromSingleAll = ContactAccountFilterCodec.toggleAccount(ContactAccountFilter.All, k1, setOf(k1))
    assertEquals(ContactAccountFilter.None, fromSingleAll)
  }

  @Test
  fun optionHelpersAndCategorySorting_prioritizeGoogleThenDeviceThenSimThenMessengers() {
    val localOpt = ContactAccountOption(null, null, contactCount = 5)
    assertTrue(localOpt.isLocalDevice)
    assertEquals(ContactAccountFilterCodec.LOCAL_KEY, localOpt.key)

    val googleOpt = ContactAccountOption("user@gmail.com", "com.google", contactCount = 12)
    assertFalse(googleOpt.isLocalDevice)

    val k1 = ContactAccountFilterCodec.keyOf("a@gmail.com", "com.google")
    val k2 = ContactAccountFilterCodec.keyOf("b@gmail.com", "com.google")
    assertEquals("NONE", ContactAccountFilter.None.canonicalFingerprint())
    assertEquals("ALL", ContactAccountFilter.All.canonicalFingerprint())
    assertEquals(
      ContactAccountFilter.selected(setOf(k1, k2)).canonicalFingerprint(),
      ContactAccountFilter.selected(setOf(k2, k1)).canonicalFingerprint(),
    )

    assertEquals(0, ContactAccountFilterCodec.accountCategoryPriority("com.google"))
    assertEquals(1, ContactAccountFilterCodec.accountCategoryPriority(null))
    assertEquals(1, ContactAccountFilterCodec.accountCategoryPriority("vnd.sec.contact.phone"))
    assertEquals(1, ContactAccountFilterCodec.accountCategoryPriority("com.oplus.contacts.local"))
    assertEquals(1, ContactAccountFilterCodec.accountCategoryPriority("com.oneplus.account.local"))
    assertEquals(2, ContactAccountFilterCodec.accountCategoryPriority("com.android.sim"))
    assertEquals(2, ContactAccountFilterCodec.accountCategoryPriority("com.android.contacts.usim"))
    assertEquals(3, ContactAccountFilterCodec.accountCategoryPriority("com.whatsapp"))
    assertEquals(3, ContactAccountFilterCodec.accountCategoryPriority("org.telegram.messenger"))
  }
}
