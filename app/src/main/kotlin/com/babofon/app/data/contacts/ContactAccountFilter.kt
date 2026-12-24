package com.babofon.app.data.contacts

import androidx.compose.runtime.Immutable
import com.babofon.app.feature.contacts.model.ContactAccount
import org.json.JSONObject
import java.util.Locale

@Immutable
data class ContactAccountOption(
  val accountName: String?,
  val accountType: String?,
  val contactCount: Int,
  val isWritable: Boolean = true,
) {
  val key: String
    get() = ContactAccountFilterCodec.keyOf(accountName, accountType)

  val isLocalDevice: Boolean
    get() = accountName.isNullOrBlank() && accountType.isNullOrBlank()
}

/**
 * Pure canonical encoding/matching logic for multi-select contact account filtering.
 * Empty key set means "All accounts" (no filtering).
 */
object ContactAccountFilterCodec {
  const val LOCAL_KEY = "local"

  fun keyOf(accountName: String?, accountType: String?): String {
    val cleanName = accountName?.trim()?.takeIf { it.isNotEmpty() }
    val cleanType = accountType?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanName == null && cleanType == null) return LOCAL_KEY
    return JSONObject().apply {
      put("t", cleanType.orEmpty())
      put("n", cleanName.orEmpty())
    }.toString()
  }

  fun parseKey(key: String): ContactAccount? {
    val trimmed = key.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed == LOCAL_KEY) return ContactAccount(accountName = null, accountType = null)
    return runCatching {
      val obj = JSONObject(trimmed)
      val type = obj.optString("t", "").trim().ifEmpty { null }
      val name = obj.optString("n", "").trim().ifEmpty { null }
      if (type == null && name == null) ContactAccount(null, null) else ContactAccount(name, type)
    }.getOrNull()
  }

  fun matches(
    filterKeys: Set<String>,
    accountName: String?,
    accountType: String?,
  ): Boolean {
    if (filterKeys.isEmpty()) return true
    return keyOf(accountName, accountType) in filterKeys
  }

  fun canonicalFingerprint(filterKeys: Set<String>): String {
    if (filterKeys.isEmpty()) return "ALL"
    return filterKeys.asSequence().sorted().joinToString("\n")
  }

  /**
   * Toggles an account inside the multi-select filter:
   * - When currently "All accounts" (empty set), selecting an account filters to ONLY that account.
   * - When already filtering, adds/removes the account; removing the last selected reverts to "All accounts".
   */
  fun toggleKey(currentKeys: Set<String>, key: String): Set<String> {
    if (key.isBlank()) return currentKeys
    if (currentKeys.isEmpty()) {
      return setOf(key)
    }
    return if (key in currentKeys) {
      val next = currentKeys - key
      if (next.isEmpty()) emptySet() else next
    } else {
      currentKeys + key
    }
  }

  fun accountCategoryPriority(accountType: String?): Int {
    val lower = accountType?.trim()?.lowercase(Locale.US).orEmpty()
    return when {
      lower == "com.google" -> 0
      lower.isEmpty() ||
        "local" in lower ||
        "phone" in lower ||
        "device" in lower ||
        "oplus" in lower ||
        "oneplus" in lower ||
        "vnd.sec.contact.phone" in lower -> 1
      "sim" in lower || "usim" in lower || "uim" in lower || "adn" in lower -> 2
      else -> 3
    }
  }
}
