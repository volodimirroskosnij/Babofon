package com.babofon.app.data.contacts

import com.babofon.app.feature.contacts.model.ContactDraft
import com.babofon.app.feature.contacts.model.EmailEntry
import com.babofon.app.feature.contacts.model.PhoneEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsSyncMapperTest {

  @Test
  fun computeSectionLetter_handlesUkrainianLatinAndSymbols() {
    assertEquals("О", ContactsSyncMapper.computeSectionLetter("Олена"))
    assertEquals("Є", ContactsSyncMapper.computeSectionLetter("євген"))
    assertEquals("A", ContactsSyncMapper.computeSectionLetter("alice"))
    assertEquals("#", ContactsSyncMapper.computeSectionLetter("+380501234567"))
    assertEquals("#", ContactsSyncMapper.computeSectionLetter("   "))
  }

  @Test
  fun computeSortKey_putsLettersBeforeNumbers() {
    val letterKey = ContactsSyncMapper.computeSortKey("Андрій", "", null)
    val numberKey = ContactsSyncMapper.computeSortKey("", "+380501234567", null)
    assertTrue(letterKey < numberKey)
  }

  @Test
  fun computeSortKey_ordersUkrainianLettersAlphabetically() {
    val aKey = ContactsSyncMapper.computeSortKey("Андрій", "", null)
    val yeKey = ContactsSyncMapper.computeSortKey("Євген", "", null)
    val zhKey = ContactsSyncMapper.computeSortKey("Жанна", "", null)
    assertTrue(aKey < yeKey)
    assertTrue(yeKey < zhKey)

    val hKey = ContactsSyncMapper.computeSortKey("Ганна", "", null)
    val gKey = ContactsSyncMapper.computeSortKey("Ґеоргій", "", null)
    val dKey = ContactsSyncMapper.computeSortKey("Дмитро", "", null)
    assertTrue(hKey < gKey)
    assertTrue(gKey < dKey)

    val yKey = ContactsSyncMapper.computeSortKey("Иван", "", null)
    val iKey = ContactsSyncMapper.computeSortKey("Іван", "", null)
    val yiKey = ContactsSyncMapper.computeSortKey("Їжак", "", null)
    val jKey = ContactsSyncMapper.computeSortKey("Йосип", "", null)
    assertTrue(yKey < iKey)
    assertTrue(iKey < yiKey)
    assertTrue(yiKey < jKey)
  }

  @Test
  fun contactDraft_validationChecksNamePhoneOrEmail() {
    assertFalse(ContactDraft().hasValidContent())
    assertTrue(ContactDraft(firstName = "Олена").hasValidContent())
    assertTrue(ContactDraft(phones = listOf(PhoneEntry("+380671234567"))).hasValidContent())
    assertTrue(ContactDraft(emails = listOf(EmailEntry("test@example.com"))).hasValidContent())
  }
}
