package com.babofon.app.data.backup

import com.babofon.app.feature.contacts.model.ContactDetail
import com.babofon.app.feature.contacts.model.ContactDraft
import com.babofon.app.feature.contacts.model.EmailEntry
import com.babofon.app.feature.contacts.model.EmailLabel
import com.babofon.app.feature.contacts.model.PhoneEntry
import com.babofon.app.feature.contacts.model.PhoneLabel
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Locale

object VCardCodec {
  private const val MAX_UNFOLDED_LINE_CHARS = 32_768
  private const val MAX_RAW_LINES = 500_000
  private const val MAX_VCARDS = 20_000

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

    fun processUnfoldedLine(line: String): Boolean {
      val trimmed = line.trim()
      if (trimmed.equals("BEGIN:VCARD", ignoreCase = true)) {
        inCard = true
        resetCard()
        return true
      }
      if (trimmed.equals("END:VCARD", ignoreCase = true)) {
        if (inCard) {
          if (firstName.isBlank() && lastName.isBlank() && fn.isNotBlank()) {
            val parts = fn.trim().split(' ', limit = 2)
            firstName = parts.getOrNull(0)?.trim().orEmpty()
            lastName = parts.getOrNull(1)?.trim().orEmpty()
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
            if (result.size >= MAX_VCARDS) {
              inCard = false
              return false
            }
          }
        }
        inCard = false
        return true
      }
      if (!inCard) return true

      val colonIndex = findHeaderValueSeparator(line)
      if (colonIndex <= 0) return true
      val header = line.substring(0, colonIndex).uppercase(Locale.ROOT)
      val rawValue = line.substring(colonIndex + 1)
      val isQuotedPrintable = header.contains("QUOTED-PRINTABLE")
      val charsetName = extractCharset(header)
      val propName = header.substringBefore(';').substringAfterLast('.')

      fun decodeScalar(raw: String): String =
        if (isQuotedPrintable) decodeQuotedPrintable(raw, charsetName) else unescape(raw)

      fun splitStructured(raw: String): List<String> =
        splitUnescapedSemicolons(raw).map { part -> decodeScalar(part) }

      when (propName) {
        "FN" -> if (fn.isBlank()) fn = decodeScalar(rawValue).trim()
        "N" -> {
          val parts = splitStructured(rawValue)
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
          val parts = splitStructured(rawValue)
          val cleaned = parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
          if (cleaned.isNotBlank() && address.isBlank()) address = cleaned
        }
        "BDAY" -> if (birthday.isBlank()) birthday = decodeScalar(rawValue).trim()
        "NOTE" -> if (note.isBlank()) note = decodeScalar(rawValue).trim()
      }
      return true
    }

    forEachUnfoldedLine(rawVcf, ::processUnfoldedLine)
    return result
  }

  /** Finds the first ':' separating property header from value, ignoring colons inside quoted parameter values. */
  private fun findHeaderValueSeparator(line: String): Int {
    var inQuotes = false
    for (i in line.indices) {
      val ch = line[i]
      if (ch == '"') {
        inQuotes = !inQuotes
      } else if (ch == ':' && !inQuotes) {
        return i
      }
    }
    return -1
  }

  private fun isQuotedPrintableLine(line: String): Boolean {
    val colonIdx = findHeaderValueSeparator(line)
    if (colonIdx <= 0) return false
    return line.substring(0, colonIdx).uppercase(Locale.ROOT).contains("QUOTED-PRINTABLE")
  }

  private fun forEachUnfoldedLine(raw: String, onLine: (String) -> Boolean) {
    val current = StringBuilder()
    var hasCurrent = false
    var currentIsQp = false
    var continueQp = false
    var linesSeen = 0
    val n = raw.length
    var i = 0

    fun flushCurrent(): Boolean {
      if (!hasCurrent) return true
      val keepGoing = onLine(current.toString())
      current.setLength(0)
      hasCurrent = false
      currentIsQp = false
      continueQp = false
      return keepGoing
    }

    fun appendCapped(fragment: String) {
      val remaining = MAX_UNFOLDED_LINE_CHARS - current.length
      if (remaining > 0) {
        current.append(fragment, 0, minOf(fragment.length, remaining))
      }
    }

    while (i <= n && linesSeen < MAX_RAW_LINES) {
      var lineEnd = i
      while (lineEnd < n && raw[lineEnd] != '\n' && raw[lineEnd] != '\r') {
        lineEnd++
      }
      val line = raw.substring(i, lineEnd)
      linesSeen++

      if (continueQp && hasCurrent) {
        if (current.isNotEmpty() && current[current.length - 1] == '=') {
          current.setLength(current.length - 1)
        }
        appendCapped(line)
        continueQp = line.endsWith("=")
      } else if ((line.startsWith(" ") || line.startsWith("\t")) && hasCurrent) {
        appendCapped(line.substring(1))
        continueQp = currentIsQp && line.endsWith("=")
      } else {
        if (!flushCurrent()) return
        hasCurrent = true
        currentIsQp = isQuotedPrintableLine(line)
        appendCapped(line)
        continueQp = currentIsQp && line.endsWith("=")
      }

      if (lineEnd >= n) break
      i = if (raw[lineEnd] == '\r' && lineEnd + 1 < n && raw[lineEnd + 1] == '\n') {
        lineEnd + 2
      } else {
        lineEnd + 1
      }
    }
    flushCurrent()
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
