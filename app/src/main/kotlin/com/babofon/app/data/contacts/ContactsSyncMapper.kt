package com.babofon.app.data.contacts

import java.text.Collator
import java.util.Locale

object ContactsSyncMapper {

  private val collatorLocal = ThreadLocal.withInitial {
    Collator.getInstance(Locale("uk", "UA")).apply {
      strength = Collator.SECONDARY
    }
  }

  fun computeSectionLetter(displayName: String): String {
    val trimmed = displayName.trim()
    if (trimmed.isEmpty()) return "#"
    val codePoint = trimmed.codePointAt(0)
    if (!Character.isLetter(codePoint)) return "#"
    val upperCodePoint = Character.toUpperCase(codePoint)
    return String(Character.toChars(upperCodePoint))
  }

  fun computeSortKey(displayName: String, primaryPhone: String, primaryEmail: String?): String {
    val base = displayName.trim().ifEmpty {
      primaryPhone.trim().ifEmpty { primaryEmail.orEmpty().trim() }
    }
    if (base.isEmpty()) return "zz_empty"
    val firstCodePoint = base.codePointAt(0)
    val prefix = if (Character.isLetter(firstCodePoint)) "0_" else "1_"
    val keyBytes = collatorLocal.get()!!.getCollationKey(base).toByteArray()
    val hex = buildString(keyBytes.size * 2) {
      for (b in keyBytes) {
        val v = b.toInt() and 0xFF
        append("0123456789abcdef"[v ushr 4])
        append("0123456789abcdef"[v and 0x0F])
      }
    }
    return prefix + hex
  }
}
