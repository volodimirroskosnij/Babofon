package com.babofon.app.data.backup

import com.babofon.app.feature.contacts.model.ContactAccount
import com.babofon.app.feature.contacts.model.ContactDetail
import com.babofon.app.feature.contacts.model.EmailEntry
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneEntry
import com.babofon.app.feature.contacts.model.PhoneLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VCardCodecTest {

  @Test
  fun encodeAndParse_roundTripsAllContactFieldsInUkrainian() {
    val original = ContactDetail(
      contactId = 1L,
      lookupKey = "k1",
      displayName = "Олена Коваленко",
      firstName = "Олена",
      lastName = "Коваленко",
      photoUri = null,
      isFavorite = true,
      phones = listOf(
        PhoneEntry("+380671234567", PhoneLabel.MOBILE),
        PhoneEntry("+380442223344", PhoneLabel.WORK),
        PhoneEntry("+380441110000", PhoneLabel.HOME),
        PhoneEntry("466", PhoneLabel.OTHER),
      ),
      emails = listOf(
        EmailEntry("olena@example.com", EmailLabel.PERSONAL),
        EmailEntry("work@example.com", EmailLabel.WORK),
        EmailEntry("other@example.com", EmailLabel.OTHER),
      ),
      address = "Київ, Хрещатик 1",
      birthday = "1995-05-12",
      note = "Робота; тест\nновий рядок",
      account = ContactAccount(null, null),
    )

    val vcf = VCardCodec.encodeAll(listOf(original))
    val parsed = VCardCodec.parseAll(vcf)

    assertEquals(1, parsed.size)
    val item = parsed.first()
    assertEquals("Олена", item.firstName)
    assertEquals("Коваленко", item.lastName)
    assertEquals(4, item.phones.size)
    assertEquals(PhoneLabel.MOBILE, item.phones[0].label)
    assertEquals(PhoneLabel.WORK, item.phones[1].label)
    assertEquals(PhoneLabel.HOME, item.phones[2].label)
    assertEquals(PhoneLabel.OTHER, item.phones[3].label)
    assertEquals(3, item.emails.size)
    assertEquals(EmailLabel.PERSONAL, item.emails[0].label)
    assertEquals(EmailLabel.WORK, item.emails[1].label)
    assertEquals(EmailLabel.OTHER, item.emails[2].label)
    assertEquals("Київ, Хрещатик 1", item.address)
    assertEquals("1995-05-12", item.birthday)
    assertEquals("Робота; тест\nновий рядок", item.note)
  }

  @Test
  fun parseAll_handlesFoldedLinesAndQuotedPrintable() {
    val raw = "BEGIN:VCARD\r\n" +
      "VERSION:2.1\r\n" +
      "FN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=D0=9C=D0=B0=D0=BC=D0=B0\r\n" +
      "TEL;CELL:+380501112233\r\n" +
      "NOTE:First line\r\n" +
      " continued\r\n" +
      "\tmore\r\n" +
      "END:VCARD\r\n"

    val parsed = VCardCodec.parseAll(raw)
    assertEquals(1, parsed.size)
    assertEquals("Мама", parsed.first().firstName)
    assertEquals("+380501112233", parsed.first().phones.first().number)
    assertEquals("First linecontinuedmore", parsed.first().note)
  }

  @Test
  fun parseAll_qpEncodedSemicolonDoesNotSplitStructuredNameOrAddress() {
    // Regression test for Bug D3: =3B in QUOTED-PRINTABLE must stay inside its structured field.
    val raw = """
      BEGIN:VCARD
      VERSION:2.1
      N;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Smith=3BJr;John;;;
      ADR;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:;;Apt 4=3B Wing B;Kyiv;;;
      END:VCARD
    """.trimIndent()

    val parsed = VCardCodec.parseAll(raw)
    assertEquals(1, parsed.size)
    assertEquals("John", parsed.first().firstName)
    assertEquals("Smith;Jr", parsed.first().lastName)
    assertEquals("Apt 4; Wing B, Kyiv", parsed.first().address)
  }

  @Test
  fun parseAll_handlesQuotedParameterColonsAndMultiSpaceFnFallback() {
    // Regression test for Bug D3: colons inside quoted parameter values must not truncate property value.
    val raw = """
      BEGIN:VCARD
      VERSION:4.0
      FN:  Іван    Петренко  
      TEL;X-NOTE="Call: urgent";TYPE=WORK:+380441112233
      ADR;LABEL="Office: 2F":;;Хрещатик 10;Київ;;;
      END:VCARD
    """.trimIndent()

    val parsed = VCardCodec.parseAll(raw)
    assertEquals(1, parsed.size)
    assertEquals("Іван", parsed.first().firstName)
    assertEquals("Петренко", parsed.first().lastName)
    assertEquals("+380441112233", parsed.first().phones.first().number)
    assertEquals(PhoneLabel.WORK, parsed.first().phones.first().label)
    assertEquals("Хрещатик 10, Київ", parsed.first().address)
  }

  @Test
  fun parseAll_isImmuneToTurkishDefaultLocaleCaseFolding() {
    // Regression test for Bug D3: lowercase "email", "mobile", "quoted-printable" under tr_TR locale.
    val prev = Locale.getDefault()
    try {
      Locale.setDefault(Locale("tr", "TR"))
      val raw = """
        BEGIN:VCARD
        VERSION:2.1
        fn;charset=utf-8;encoding=quoted-printable:=D0=9E=D0=BB=D0=B5=D0=BD=D0=B0
        tel;type=mobile:+380671234567
        email;type=work:olena@work.ua
        END:VCARD
      """.trimIndent()

      val parsed = VCardCodec.parseAll(raw)
      assertEquals(1, parsed.size)
      assertEquals("Олена", parsed.first().firstName)
      assertEquals(PhoneLabel.MOBILE, parsed.first().phones.first().label)
      assertEquals("olena@work.ua", parsed.first().emails.first().address)
      assertEquals(EmailLabel.WORK, parsed.first().emails.first().label)
    } finally {
      Locale.setDefault(prev)
    }
  }

  @Test
  fun parseAll_handlesEscapedSemicolonsLiteralBackslashN_qpSoftBreaksAndGroups() {
    val raw = """
      BEGIN:VCARD
      VERSION:3.0
      N:Кова\;ль;Іван;;;
      item1.TEL;TYPE=CELL:+380671112233
      NOTE:Path C:\\new\\test
      END:VCARD
      BEGIN:VCARD
      VERSION:2.1
      FN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=D0=9F=D1=80=D0=B8=
      =D0=B2=D1=96=D1=82
      TEL;WORK:+380441234567
      END:VCARD
    """.trimIndent()

    val parsed = VCardCodec.parseAll(raw)
    assertEquals(2, parsed.size)

    val first = parsed[0]
    assertEquals("Кова;ль", first.lastName)
    assertEquals("Іван", first.firstName)
    assertEquals("+380671112233", first.phones.first().number)
    assertEquals("Path C:\\new\\test", first.note)

    val second = parsed[1]
    assertEquals("Привіт", second.firstName)
    assertEquals("+380441234567", second.phones.first().number)
  }

  @Test
  fun parseAll_handlesQuotedCharsetEmojiInQpStrictTypeTokensAndSkipsEmptyCards() {
    val raw = """
      BEGIN:VCARD
      VERSION:3.0
      NOTE:Only note without name phone or email
      END:VCARD
      BEGIN:VCARD
      VERSION:3.0
      FN;CHARSET="UTF-8";ENCODING=QUOTED-PRINTABLE:=D0=90=D0=BD=D0=BD=D0=B0 😀
      TEL;TYPE=VOICE;X-CUSTOM=WORKBENCH:+380501112233
      END:VCARD
    """.trimIndent()

    val parsed = VCardCodec.parseAll(raw)
    assertEquals(1, parsed.size)
    assertEquals("Анна", parsed.first().firstName)
    assertEquals("😀", parsed.first().lastName)
    assertEquals(PhoneLabel.OTHER, parsed.first().phones.first().label)
  }

  @Test
  fun encodeAll_sanitizesNewlinesInSingleLineFields() {
    val contact = ContactDetail(
      contactId = 2L,
      lookupKey = "k2",
      displayName = "Test",
      firstName = "Test",
      lastName = "",
      photoUri = null,
      isFavorite = false,
      phones = listOf(PhoneEntry("+380671234567\r\nEMAIL:injected@evil.com", PhoneLabel.MOBILE)),
      emails = listOf(EmailEntry("good@example.com\nTEL:999", EmailLabel.PERSONAL)),
      address = "",
      birthday = "1990-01-01\r\nNOTE:bad",
      note = "",
      account = ContactAccount(null, null),
    )
    val encoded = VCardCodec.encodeAll(listOf(contact))
    assertFalse(encoded.lines().any { it.startsWith("EMAIL:injected") })
    assertFalse(encoded.lines().any { it.startsWith("TEL:999") })
    assertFalse(encoded.lines().any { it.startsWith("NOTE:bad") })
  }

  @Test
  fun parseAll_handlesLargeFoldedLineInLinearTimeAndCapsLength() {
    val folded = buildString {
      appendLine("BEGIN:VCARD")
      appendLine("VERSION:3.0")
      appendLine("FN:Stress Test")
      append("NOTE:start")
      repeat(50_000) { append("\n a") }
      appendLine()
      appendLine("END:VCARD")
    }
    val parsed = VCardCodec.parseAll(folded)
    assertEquals(1, parsed.size)
    assertEquals("Stress", parsed.first().firstName)
    assertTrue(parsed.first().note.length <= 32_768)
  }
}
