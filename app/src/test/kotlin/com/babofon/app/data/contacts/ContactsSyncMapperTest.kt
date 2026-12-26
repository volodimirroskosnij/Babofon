package com.babofon.app.data.contacts

import com.babofon.app.feature.contacts.model.ContactDraft
import com.babofon.app.feature.contacts.model.EmailEntry
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneEntry
import com.babofon.app.feature.contacts.model.PhoneLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsSyncMapperTest {

  @Test
  fun computeSectionLetter_handlesUkrainianLatinDigitsEmojiAndBlank() {
    assertEquals("О", ContactsSyncMapper.computeSectionLetter("Олена"))
    assertEquals("Є", ContactsSyncMapper.computeSectionLetter("євген"))
    assertEquals("Ґ", ContactsSyncMapper.computeSectionLetter("ґеоргій"))
    assertEquals("І", ContactsSyncMapper.computeSectionLetter("іван"))
    assertEquals("Ї", ContactsSyncMapper.computeSectionLetter("їжак"))
    assertEquals("A", ContactsSyncMapper.computeSectionLetter("alice"))
    assertEquals("Z", ContactsSyncMapper.computeSectionLetter("  zara"))
    assertEquals("#", ContactsSyncMapper.computeSectionLetter("+380501234567"))
    assertEquals("#", ContactsSyncMapper.computeSectionLetter("12345"))
    assertEquals("#", ContactsSyncMapper.computeSectionLetter("😀 Emoji"))
    assertEquals("#", ContactsSyncMapper.computeSectionLetter("   "))
  }

  @Test
  fun computeSortKey_putsLettersBeforeNumbersAndHandlesFallbacks() {
    val letterKey = ContactsSyncMapper.computeSortKey("Андрій", "", null)
    val latinKey = ContactsSyncMapper.computeSortKey("Alice", "", null)
    val numberKey = ContactsSyncMapper.computeSortKey("", "+380501234567", null)
    val emailKey = ContactsSyncMapper.computeSortKey("", "", "test@example.com")
    val emptyKey = ContactsSyncMapper.computeSortKey("", "", null)

    assertTrue(letterKey < numberKey)
    assertTrue(latinKey < numberKey)
    assertTrue(emailKey < numberKey)
    assertEquals("zz_empty", emptyKey)
    assertTrue(numberKey < emptyKey)
  }

  @Test
  fun computeSortKey_ordersUkrainianLettersAlphabetically() {
    val ordered = listOf(
      "Андрій",
      "Борис",
      "Василь",
      "Ганна",
      "Ґеоргій",
      "Дмитро",
      "Едуард",
      "Євген",
      "Жанна",
      "Захар",
      "Иван",
      "Іван",
      "Їжак",
      "Йосип",
      "Ярослав",
    )
    val keys = ordered.map { ContactsSyncMapper.computeSortKey(it, "", null) }
    for (i in 0 until keys.lastIndex) {
      assertTrue(
        "Expected '${ordered[i]}' (${keys[i]}) < '${ordered[i + 1]}' (${keys[i + 1]})",
        keys[i] < keys[i + 1],
      )
    }
  }

  @Test
  fun contactDraft_validationChecksNamePhoneOrEmailOnly() {
    assertFalse(ContactDraft().hasValidContent())
    assertFalse(ContactDraft(firstName = "   ", lastName = "\t").hasValidContent())
    assertFalse(ContactDraft(address = "Київ", note = "Нотатка", birthday = "1990-01-01").hasValidContent())
    assertTrue(ContactDraft(firstName = "Олена").hasValidContent())
    assertTrue(ContactDraft(lastName = "Коваленко").hasValidContent())
    assertTrue(ContactDraft(phones = listOf(PhoneEntry(""), PhoneEntry("+380671234567"))).hasValidContent())
    assertTrue(ContactDraft(emails = listOf(EmailEntry("test@example.com"))).hasValidContent())
  }

  @Test
  fun phoneAndEmailLabels_mapAndroidTypesAndGenerateUniqueEntryIds() {
    assertEquals(PhoneLabel.MOBILE, PhoneLabel.fromAndroidType(PhoneLabel.MOBILE.androidType))
    assertEquals(PhoneLabel.WORK, PhoneLabel.fromAndroidType(PhoneLabel.WORK.androidType))
    assertEquals(PhoneLabel.HOME, PhoneLabel.fromAndroidType(PhoneLabel.HOME.androidType))
    assertEquals(PhoneLabel.OTHER, PhoneLabel.fromAndroidType(PhoneLabel.OTHER.androidType))
    assertEquals(PhoneLabel.OTHER, PhoneLabel.fromAndroidType(999))

    assertEquals(EmailLabel.PERSONAL, EmailLabel.fromAndroidType(EmailLabel.PERSONAL.androidType))
    assertEquals(EmailLabel.WORK, EmailLabel.fromAndroidType(EmailLabel.WORK.androidType))
    assertEquals(EmailLabel.OTHER, EmailLabel.fromAndroidType(EmailLabel.OTHER.androidType))
    assertEquals(EmailLabel.OTHER, EmailLabel.fromAndroidType(-1))

    val p1 = PhoneEntry("+380671111111")
    val p2 = PhoneEntry("+380671111111")
    assertNotEquals(p1.id, p2.id)

    val e1 = EmailEntry("a@b.com")
    val e2 = EmailEntry("a@b.com")
    assertNotEquals(e1.id, e2.id)
  }
}
