package com.babofon.app.data.contacts

import androidx.compose.runtime.Immutable
import com.babofon.app.feature.contacts.model.ContactAccount
import org.json.JSONObject
import java.util.Locale

enum class ContactAccountFilterMode {
  NONE,
  SELECTED,
  ALL,
}

@Immutable
data class ContactAccountFilter(
  val mode: ContactAccountFilterMode = ContactAccountFilterMode.NONE,
  val selectedKeys: Set<String> = emptySet(),
) {
  val isAll: Boolean
    get() = mode == ContactAccountFilterMode.ALL

  val isNone: Boolean
    get() = mode == ContactAccountFilterMode.NONE

  /** True whenever the app should NOT use unfiltered system contacts/call-log cached names. */
  val isFiltered: Boolean
    get() = mode != ContactAccountFilterMode.ALL

  fun matches(accountName: String?, accountType: String?): Boolean = when (mode) {
    ContactAccountFilterMode.NONE -> false
    ContactAccountFilterMode.ALL -> true
    ContactAccountFilterMode.SELECTED -> ContactAccountFilterCodec.keyOf(accountName, accountType) in selectedKeys
  }

  fun canonicalFingerprint(): String = when (mode) {
    ContactAccountFilterMode.NONE -> "NONE"
    ContactAccountFilterMode.ALL -> "ALL"
    ContactAccountFilterMode.SELECTED -> "SELECTED:" + selectedKeys.asSequence().sorted().joinToString("\n")
  }

  fun diagnosticsLabel(): String = when (mode) {
    ContactAccountFilterMode.NONE -> "NONE"
    ContactAccountFilterMode.ALL -> "ALL"
    ContactAccountFilterMode.SELECTED -> "CUSTOM(${selectedKeys.size})"
  }

  /** Returns a filter guaranteed to include [accountName]/[accountType] (turns NONE -> SELECTED, appends to SELECTED). */
  fun includingAccount(accountName: String?, accountType: String?): ContactAccountFilter {
    if (isAll || matches(accountName, accountType)) return this
    val key = ContactAccountFilterCodec.keyOf(accountName, accountType)
    return selected(selectedKeys + key)
  }

  companion object {
    val None = ContactAccountFilter(ContactAccountFilterMode.NONE, emptySet())
    val All = ContactAccountFilter(ContactAccountFilterMode.ALL, emptySet())

    fun selected(keys: Set<String>): ContactAccountFilter {
      val clean = keys.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
      return if (clean.isEmpty()) None else ContactAccountFilter(ContactAccountFilterMode.SELECTED, clean)
    }
  }
}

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
 * Pure canonical encoding and multi-select toggle logic for contact account filtering.
 * Default state is [ContactAccountFilter.None] (no accounts selected until the user explicitly chooses).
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

  /**
   * Toggles a single account inside the multi-select picker:
   * - From [ContactAccountFilterMode.NONE]: selects ONLY that account.
   * - From [ContactAccountFilterMode.ALL]: switches to SELECTED with all other known accounts (or NONE).
   * - From [ContactAccountFilterMode.SELECTED]: adds or removes the account; removing the last returns NONE.
   */
  fun toggleAccount(
    current: ContactAccountFilter,
    key: String,
    allKnownKeys: Set<String> = emptySet(),
  ): ContactAccountFilter {
    val cleanKey = key.trim()
    if (cleanKey.isEmpty()) return current
    return when (current.mode) {
      ContactAccountFilterMode.NONE -> ContactAccountFilter.selected(setOf(cleanKey))
      ContactAccountFilterMode.ALL -> {
        val remaining = allKnownKeys - cleanKey
        if (remaining.isEmpty()) ContactAccountFilter.None else ContactAccountFilter.selected(remaining)
      }
      ContactAccountFilterMode.SELECTED -> {
        val next = if (cleanKey in current.selectedKeys) {
          current.selectedKeys - cleanKey
        } else {
          current.selectedKeys + cleanKey
        }
        ContactAccountFilter.selected(next)
      }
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
