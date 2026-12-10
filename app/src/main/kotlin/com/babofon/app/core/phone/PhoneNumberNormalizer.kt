package com.babofon.app.core.phone

import android.content.Context
import android.telephony.TelephonyManager
import com.google.i18n.phonenumbers.PhoneNumberUtil
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.LinkedHashMap
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class AnalyzedPhone(
  val e164: String,
  val comparisonKey: String,
  val formatted: String,
)

@Singleton
class PhoneNumberNormalizer private constructor(
  private val context: Context?,
  @Suppress("UNUSED_PARAMETER") marker: Unit,
) {
  @Inject
  constructor(@ApplicationContext context: Context) : this(context, Unit)

  constructor() : this(null, Unit)

  private val phoneUtil: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }
  private val analysisCacheLock = Any()
  private val analysisCache = object : LinkedHashMap<String, AnalyzedPhone>(512, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AnalyzedPhone>?): Boolean =
      size > 4096
  }

  private class CachedRegion(
    val updatedAtMillis: Long,
    val region: String,
  )

  @Volatile
  private var cachedRegion: CachedRegion? = null

  fun defaultRegion(): String {
    if (context == null) {
      val localeCountry = Locale.getDefault().country.trim()
      if (localeCountry.length == 2 && localeCountry.all { it in 'a'..'z' || it in 'A'..'Z' }) {
        return localeCountry.uppercase(Locale.US)
      }
      return "UA"
    }
    val now = System.currentTimeMillis()
    val cached = cachedRegion
    if (cached != null && now - cached.updatedAtMillis < 5_000L) {
      return cached.region
    }
    val resolved = resolveRegionUncached()
    cachedRegion = CachedRegion(now, resolved)
    return resolved
  }

  private fun resolveRegionUncached(): String {
    val tm = runCatching { context?.getSystemService(TelephonyManager::class.java) }.getOrNull()
    val candidates = listOf(
      tm?.simCountryIso,
      tm?.networkCountryIso,
      Locale.getDefault().country,
    )
    for (candidate in candidates) {
      val code = candidate?.trim().orEmpty()
      if (code.length == 2 && code.all { it in 'a'..'z' || it in 'A'..'Z' }) {
        return code.uppercase(Locale.US)
      }
    }
    return "UA"
  }

  fun hasConflictingE164(e164A: String, e164B: String): Boolean =
    e164A.startsWith("+") && e164B.startsWith("+") && e164A != e164B

  private fun isAlphanumericSender(raw: String): Boolean = raw.any { it.isLetter() }

  private fun isUssdOrMmi(raw: String): Boolean = raw.contains('*') || raw.contains('#')

  fun analyze(raw: String, region: String = defaultRegion()): AnalyzedPhone {
    val cleaned = raw.trim()
    if (cleaned.isEmpty()) return AnalyzedPhone("", "", "")
    if (isAlphanumericSender(cleaned)) {
      return AnalyzedPhone(
        e164 = cleaned,
        comparisonKey = "alpha:" + cleaned.lowercase(Locale.ROOT),
        formatted = cleaned,
      )
    }
    if (isUssdOrMmi(cleaned)) {
      return AnalyzedPhone(e164 = cleaned, comparisonKey = cleaned, formatted = cleaned)
    }

    val cacheKey = "$region\u0000$cleaned"
    synchronized(analysisCacheLock) {
      analysisCache[cacheKey]?.let { return it }
    }

    val computed = runCatching {
      val parsed = phoneUtil.parse(cleaned, region)
      if (phoneUtil.isValidNumber(parsed)) {
        val e164 = phoneUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
        val digits = e164.filter { it.isDigit() }
        val key = if (digits.length >= 9) digits.takeLast(9) else digits
        val fmtMode = if (parsed.countryCode == phoneUtil.getCountryCodeForRegion(region)) {
          PhoneNumberUtil.PhoneNumberFormat.NATIONAL
        } else {
          PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL
        }
        val formatted = phoneUtil.format(parsed, fmtMode)
        AnalyzedPhone(e164 = e164, comparisonKey = key, formatted = formatted)
      } else {
        fallbackAnalyze(cleaned)
      }
    }.getOrElse { fallbackAnalyze(cleaned) }

    synchronized(analysisCacheLock) {
      analysisCache[cacheKey] = computed
    }
    return computed
  }

  private fun fallbackAnalyze(cleaned: String): AnalyzedPhone {
    val e164 = digitsOnlyWithPlus(cleaned)
    val digits = e164.filter { it.isDigit() }
    val key = if (digits.length >= 9) digits.takeLast(9) else digits
    return AnalyzedPhone(e164 = e164, comparisonKey = key, formatted = cleaned)
  }

  fun normalizeToE164(raw: String, region: String = defaultRegion()): String =
    analyze(raw, region).e164

  fun formatForDisplay(raw: String, region: String = defaultRegion()): String =
    analyze(raw, region).formatted

  fun comparisonKey(raw: String, region: String = defaultRegion()): String =
    analyze(raw, region).comparisonKey

  fun toT9Digits(text: String): String = buildString(text.length) {
    for (ch in text.lowercase(Locale.getDefault())) {
      val digit = charToT9Digit(ch)
      if (digit != null) append(digit)
    }
  }

  private fun digitsOnlyWithPlus(raw: String): String {
    val hasPlus = raw.startsWith('+')
    val digits = raw.filter { it.isDigit() }
    return if (hasPlus && digits.isNotEmpty()) "+$digits" else digits
  }

  private fun charToT9Digit(ch: Char): Char? = when (ch) {
    in '0'..'9' -> ch
    'a', 'b', 'c', 'а', 'б', 'в', 'г', 'ґ' -> '2'
    'd', 'e', 'f', 'д', 'е', 'є', 'ж', 'ё' -> '3'
    'g', 'h', 'i', 'з', 'и', 'і', 'ї', 'ы' -> '4'
    'j', 'k', 'l', 'й', 'к', 'л', 'м' -> '5'
    'm', 'n', 'o', 'н', 'о', 'п', 'р' -> '6'
    'p', 'q', 'r', 's', 'с', 'т', 'у', 'ф' -> '7'
    't', 'u', 'v', 'х', 'ц', 'ч', 'ш', 'ъ' -> '8'
    'w', 'x', 'y', 'z', 'щ', 'ь', 'э', 'ю', 'я' -> '9'
    else -> null
  }
}
