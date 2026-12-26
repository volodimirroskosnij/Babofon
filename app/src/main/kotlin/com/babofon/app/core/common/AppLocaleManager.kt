package com.babofon.app.core.common

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.os.StrictMode
import com.babofon.app.core.model.AppLanguage
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}

@Singleton
class AppLocaleManager @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  companion object {
    private const val PREFS_NAME = "app_locale_prefs"
    private const val KEY_LANGUAGE_TAG = "language_tag"

    fun wrapContext(base: Context): Context {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
      val oldPolicy = StrictMode.allowThreadDiskReads()
      val tag = try {
        base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
          .getString(KEY_LANGUAGE_TAG, null)
          ?.takeIf { it.isNotBlank() }
      } finally {
        StrictMode.setThreadPolicy(oldPolicy)
      }
      val locale = if (tag != null) {
        Locale.forLanguageTag(tag)
      } else {
        runCatching {
          Resources.getSystem().configuration.locales.takeIf { !it.isEmpty }?.get(0)
        }.getOrNull() ?: return base
      }
      val currentLocale = base.resources.configuration.locales.takeIf { !it.isEmpty }?.get(0)
      if (currentLocale != null && currentLocale.toLanguageTag() == locale.toLanguageTag()) {
        return base
      }
      Locale.setDefault(locale)
      val config = Configuration(base.resources.configuration)
      config.setLocales(LocaleList(locale))
      config.setLayoutDirection(locale)
      return base.createConfigurationContext(config)
    }

    /** Returns a Context reflecting the latest runtime app language on API 26–32 (no-op on API 33+). */
    fun localizedContext(base: Context): Context = wrapContext(base)
  }

  fun readCurrentLanguage(): AppLanguage {
    val tags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val localeManager = context.getSystemService(LocaleManager::class.java)
      localeManager?.applicationLocales?.toLanguageTags().orEmpty()
    } else {
      context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(KEY_LANGUAGE_TAG, "")
        .orEmpty()
    }
    return when {
      tags.startsWith("uk") -> AppLanguage.UKRAINIAN
      tags.startsWith("en") -> AppLanguage.ENGLISH
      else -> AppLanguage.SYSTEM
    }
  }

  fun isUkrainianActive(): Boolean {
    val lang = readCurrentLanguage()
    return lang == AppLanguage.UKRAINIAN ||
      (lang == AppLanguage.SYSTEM && Locale.getDefault().language == "uk")
  }

  /** Updates the app language and returns true if the caller should recreate Activity (< API 33). */
  fun setLanguage(language: AppLanguage): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val localeManager = context.getSystemService(LocaleManager::class.java) ?: return false
      localeManager.applicationLocales = if (language.tag == null) {
        LocaleList.getEmptyLocaleList()
      } else {
        LocaleList.forLanguageTags(language.tag)
      }
      return false
    }
    val tag = language.tag
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val prev = prefs.getString(KEY_LANGUAGE_TAG, null)
    if (prev == tag) return false
    prefs.edit().apply {
      if (tag == null) {
        remove(KEY_LANGUAGE_TAG)
      } else {
        putString(KEY_LANGUAGE_TAG, tag)
      }
    }.commit()
    if (tag != null) {
      Locale.setDefault(Locale.forLanguageTag(tag))
    } else {
      val systemLocale = runCatching {
        Resources.getSystem().configuration.locales.takeIf { !it.isEmpty }?.get(0)
      }.getOrNull()
      if (systemLocale != null) {
        Locale.setDefault(systemLocale)
      }
    }
    return true
  }
}
