package com.babofon.app.data.backup

import com.babofon.app.feature.contacts.model.ContactDetail
import com.babofon.app.feature.contacts.model.ContactDraft
import com.babofon.app.feature.contacts.model.EmailEntry
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneEntry
import com.babofon.app.feature.contacts.model.PhoneLabel
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

object VCardCodec {

  fun encodeAll(contacts: List<ContactDetail>): String = buildString {
    contacts.forEach { contact ->
      appendLine("BEGIN:VCARD")
      appendLine("VERSION:3.0")
      val fn = contact.displayName.ifBlank {
        listOf(contact.firstName, contact.lastName).filter { it.isNotBlank() }.joinToString(" ")
      }
      if (fn.isNotBlank()) {
        appendLine("FN:${escape(fn)}")
      }
      appendLine("N:${escape(contact.lastName)};${escape(contact.firstName)};;;")
      contact.phones.filter { it.number.isNotBlank() }.forEach { phone ->
        val type = when (phone.label) {
          PhoneLabel.MOBILE -> "CELL"
          PhoneLabel.WORK -> "WORK"
          PhoneLabel.HOME -> "HOME"
          PhoneLabel.OTHER -> "VOICE"
        }
        val cleanPhone = sanitizeSingleLine(phone.number)
        if (cleanPhone.isNotEmpty()) {
          appendLine("TEL;TYPE=$type:$cleanPhone")
        }
      }
      contact.emails.filter { it.address.isNotBlank() }.forEach { email ->
        val type = when (email.label) {
          EmailLabel.PERSONAL -> "HOME"
          EmailLabel.WORK -> "WORK"
          EmailLabel.OTHER -> "INTERNET"
        }
        val cleanEmail = sanitizeSingleLine(email.address)
        if (cleanEmail.isNotEmpty()) {
          appendLine("EMAIL;TYPE=$type:$cleanEmail")
        }
      }
      if (contact.address.isNotBlank()) {
        appendLine("ADR;TYPE=HOME:;;${escape(contact.address)};;;;")
      }
      val cleanBday = sanitizeSingleLine(contact.birthday)
      if (cleanBday.isNotEmpty()) {
        appendLine("BDAY:$cleanBday")
      }
      if (contact.note.isNotBlank()) {
        appendLine("NOTE:${escape(contact.note)}")
      }
      appendLine("END:VCARD")
    }
  }

  fun parseAll(rawVcf: String): List<ContactDraft> {
    val unfolded = unfoldLines(rawVcf)
    val result = mutableListOf<ContactDraft>()
    var inCard = false
    var fn = ""
    var firstName = ""
    var lastName = ""
    val phones = mutableListOf<PhoneEntry>()
    val emails = mutableListOf<EmailEntry>()
    var address = ""
    var birthday = ""
    var note = ""

    fun resetCard() {
      fn = ""
      firstName = ""
      lastName = ""
      phones.clear()
      emails.clear()
      address = ""
      birthday = ""
      note = ""
    }

    for (line in unfolded) {
      val trimmed = line.trim()
      if (trimmed.equals("BEGIN:VCARD", ignoreCase = true)) {
        inCard = true
        resetCard()
        continue
      }
      if (trimmed.equals("END:VCARD", ignoreCase = true)) {
        if (inCard) {
          if (firstName.isBlank() && lastName.isBlank() && fn.isNotBlank()) {
            val parts = fn.split(' ', limit = 2)
            firstName = parts.getOrNull(0).orEmpty()
            lastName = parts.getOrNull(1).orEmpty()
          }
          val draft = ContactDraft(
            firstName = firstName,
            lastName = lastName,
            phones = phones.toList(),
            emails = emails.toList(),
            address = address,
            birthday = birthday,
            note = note,
          )
          if (draft.hasValidContent()) {
            result.add(draft)
          }
        }
        inCard = false
        continue
      }
      if (!inCard) continue

      val colonIndex = line.indexOf(':')
      if (colonIndex <= 0) continue
      val header = line.substring(0, colonIndex).uppercase()
      val rawValue = line.substring(colonIndex + 1)
      val isQuotedPrintable = header.contains("QUOTED-PRINTABLE")
      val charsetName = extractCharset(header)
      val propName = header.substringBefore(';').substringAfterLast('.')

      fun decodeScalar(raw: String): String =
        if (isQuotedPrintable) decodeQuotedPrintable(raw, charsetName) else unescape(raw)

      when (propName) {
        "FN" -> if (fn.isBlank()) fn = decodeScalar(rawValue).trim()
        "N" -> {
          val decodedRaw = if (isQuotedPrintable) decodeQuotedPrintable(rawValue, charsetName) else rawValue
          val parts = if (isQuotedPrintable) decodedRaw.split(';') else splitUnescapedSemicolons(decodedRaw).map(::unescape)
          val nLast = parts.getOrNull(0)?.trim().orEmpty()
          val nFirst = parts.getOrNull(1)?.trim().orEmpty()
          if (nFirst.isNotBlank() || nLast.isNotBlank()) {
            firstName = nFirst
            lastName = nLast
          }
        }
        "TEL" -> {
          val num = decodeScalar(rawValue).trim()
          if (num.isNotEmpty()) {
            val typeTokens = extractTypeTokens(header)
            val label = when {
              "WORK" in typeTokens -> PhoneLabel.WORK
              "HOME" in typeTokens -> PhoneLabel.HOME
              "CELL" in typeTokens || "MOBILE" in typeTokens -> PhoneLabel.MOBILE
              else -> PhoneLabel.OTHER
            }
            phones.add(PhoneEntry(number = num, label = label))
          }
        }
        "EMAIL" -> {
          val addr = decodeScalar(rawValue).trim()
          if (addr.isNotEmpty()) {
            val typeTokens = extractTypeTokens(header)
            val label = when {
              "WORK" in typeTokens -> EmailLabel.WORK
              "HOME" in typeTokens -> EmailLabel.PERSONAL
              else -> EmailLabel.OTHER
            }
            emails.add(EmailEntry(address = addr, label = label))
          }
        }
        "ADR" -> {
          val decodedRaw = if (isQuotedPrintable) decodeQuotedPrintable(rawValue, charsetName) else rawValue
          val parts = if (isQuotedPrintable) decodedRaw.split(';') else splitUnescapedSemicolons(decodedRaw).map(::unescape)
          val cleaned = parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
          if (cleaned.isNotBlank() && address.isBlank()) address = cleaned
        }
        "BDAY" -> if (birthday.isBlank()) birthday = decodeScalar(rawValue).trim()
        "NOTE" -> if (note.isBlank()) note = decodeScalar(rawValue).trim()
      }
    }
    return result
  }

  private fun isQuotedPrintableLine(line: String): Boolean {
    val colonIdx = line.indexOf(':')
    if (colonIdx <= 0) return false
    return line.substring(0, colonIdx).uppercase().contains("QUOTED-PRINTABLE")
  }

  private fun unfoldLines(raw: String): List<String> {
    val lines = raw.replace("\r\n", "\n").replace("\r", "\n").split('\n')
    val unfolded = ArrayList<String>(lines.size)
    var continueQp = false
    for (line in lines) {
      if (continueQp && unfolded.isNotEmpty()) {
        val prev = unfolded.last().dropLast(1)
        unfolded[unfolded.lastIndex] = prev + line
        continueQp = line.endsWith("=")
      } else if ((line.startsWith(" ") || line.startsWith("\t")) && unfolded.isNotEmpty()) {
        unfolded[unfolded.lastIndex] = unfolded.last() + line.drop(1)
        continueQp = isQuotedPrintableLine(unfolded.last()) && line.endsWith("=")
      } else {
        unfolded.add(line)
        continueQp = isQuotedPrintableLine(line) && line.endsWith("=")
      }
    }
    return unfolded
  }

  private fun sanitizeSingleLine(text: String): String =
    text.replace("\r", "").replace("\n", "").trim()

  private fun escape(text: String): String =
    text
      .replace("\\", "\\\\")
      .replace("\r\n", "\\n")
      .replace("\r", "\\n")
      .replace("\n", "\\n")
      .replace(";", "\\;")
      .replace(",", "\\,")

  private fun unescape(text: String): String = buildString(text.length) {
    var i = 0
    while (i < text.length) {
      val ch = text[i]
      if (ch == '\\' && i + 1 < text.length) {
        when (val next = text[i + 1]) {
          'n', 'N' -> append('\n')
          '\\', ';', ',' -> append(next)
          else -> {
            append('\\')
            append(next)
          }
        }
        i += 2
      } else {
        append(ch)
        i++
      }
    }
  }

  private fun splitUnescapedSemicolons(text: String): List<String> {
    val parts = mutableListOf<String>()
    val current = StringBuilder()
    var i = 0
    while (i < text.length) {
      val ch = text[i]
      if (ch == '\\' && i + 1 < text.length) {
        current.append(ch).append(text[i + 1])
        i += 2
      } else if (ch == ';') {
        parts.add(current.toString())
        current.setLength(0)
        i++
      } else {
        current.append(ch)
        i++
      }
    }
    parts.add(current.toString())
    return parts
  }

  private fun extractTypeTokens(upperHeader: String): Set<String> {
    val params = upperHeader.split(';').drop(1)
    val tokens = HashSet<String>()
    for (param in params) {
      val trimmed = param.trim()
      when {
        trimmed.startsWith("TYPE=") -> {
          trimmed.substringAfter("TYPE=").split(',').forEach { value ->
            val clean = value.trim().trim('"')
            if (clean.isNotEmpty()) tokens.add(clean)
          }
        }
        '=' !in trimmed && trimmed.isNotEmpty() -> tokens.add(trimmed.trim('"'))
      }
    }
    return tokens
  }

  private fun extractCharset(upperHeader: String): String {
    val param = upperHeader.split(';').firstOrNull { it.trim().startsWith("CHARSET=") } ?: return "UTF-8"
    return param.substringAfter("CHARSET=").trim().trim('"').ifEmpty { "UTF-8" }
  }

  private fun decodeQuotedPrintable(input: String, charsetName: String = "UTF-8"): String {
    val charset = runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
    val out = ByteArrayOutputStream()
    val literalBuf = StringBuilder()
    var i = 0
    while (i < input.length) {
      val ch = input[i]
      if (ch == '=' && i + 2 < input.length) {
        val hex = input.substring(i + 1, i + 3)
        val byteVal = if (hex.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }) {
          hex.toIntOrNull(16)
        } else {
          null
        }
        if (byteVal != null) {
          if (literalBuf.isNotEmpty()) {
            out.write(literalBuf.toString().toByteArray(charset))
            literalBuf.setLength(0)
          }
          out.write(byteVal)
          i += 3
          continue
        }
      }
      literalBuf.append(ch)
      i++
    }
    if (literalBuf.isNotEmpty()) {
      out.write(literalBuf.toString().toByteArray(charset))
    }
    return String(out.toByteArray(), charset)
  }
}
