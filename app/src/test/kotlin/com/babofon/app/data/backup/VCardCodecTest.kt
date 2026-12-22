package com.babofon.app.data.backup

import com.babofon.app.feature.contacts.model.ContactDetail
import com.babofon.app.feature.contacts.model.ContactAccount
import com.babofon.app.feature.contacts.model.EmailEntry
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneEntry
import com.babofon.app.feature.contacts.model.PhoneLabel
import org.junit.Assert.assertEquals
import org.junit.Test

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
      ),
      emails = listOf(
        EmailEntry("olena@example.com", EmailLabel.PERSONAL),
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
    assertEquals(2, item.phones.size)
    assertEquals("+380671234567", item.phones[0].number)
    assertEquals(PhoneLabel.MOBILE, item.phones[0].label)
    assertEquals(PhoneLabel.WORK, item.phones[1].label)
    assertEquals("olena@example.com", item.emails.first().address)
    assertEquals("Київ, Хрещатик 1", item.address)
    assertEquals("1995-05-12", item.birthday)
    assertEquals("Робота; тест\nновий рядок", item.note)
  }

  @Test
  fun parseAll_handlesFoldedLinesAndQuotedPrintable() {
    val raw = """
      BEGIN:VCARD
      VERSION:2.1
      FN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=D0=9C=D0=B0=D0=BC=D0=B0
      TEL;CELL:+380501112233
      NOTE:First line
       continued
      END:VCARD
    """.trimIndent()

    val parsed = VCardCodec.parseAll(raw)
    assertEquals(1, parsed.size)
    assertEquals("Мама", parsed.first().firstName)
    assertEquals("+380501112233", parsed.first().phones.first().number)
    assertEquals("First linecontinued", parsed.first().note)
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
  fun parseAll_handlesQuotedCharsetEmojiInQpAndStrictTypeTokens() {
    val raw = """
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
    assert(parsed.first().note.length <= 32_768)
  }
}
