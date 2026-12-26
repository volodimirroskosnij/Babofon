package com.babofon.app.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.babofon.app.core.model.DefaultSimPreference
import com.babofon.app.core.model.ThemeMode
import com.babofon.app.data.contacts.ContactAccountFilter
import com.babofon.app.data.contacts.ContactAccountFilterMode
import com.babofon.app.ui.theme.BuiltinThemeIds
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore(name = "android_fon_prefs")

data class UserSettings(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val defaultSim: DefaultSimPreference = DefaultSimPreference.ASK,
  val preferredAccountName: String? = null,
  val preferredAccountType: String? = null,
  val hasAccountPref: Boolean = false,
  val contactAccountFilter: ContactAccountFilter = ContactAccountFilter.None,
  val enlargedContactPhoto: Boolean = false,
  val themePackId: String = BuiltinThemeIds.DEFAULT,
  val festiveBackgroundEnabled: Boolean = true,
  val snowfallEnabled: Boolean = true,
  val garlandEnabled: Boolean = true,
  val smsComposeWarningEnabled: Boolean = true,
  val silentUnknownCallersEnabled: Boolean = false,
  val cameraFlashBlockEnabled: Boolean = false,
)

data class VersionTrackingState(
  val lastSeenVersion: String = "",
  val pendingUpdateVersion: String = "",
  val pendingUpdateNotes: String = "",
  val hasPriorSettings: Boolean = false,
)

@Singleton
class AppPreferences @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val DEFAULT_SIM = stringPreferencesKey("default_sim")
    val PREFERRED_ACCOUNT_NAME = stringPreferencesKey("preferred_account_name")
    val PREFERRED_ACCOUNT_TYPE = stringPreferencesKey("preferred_account_type")
    val HAS_ACCOUNT_PREF = booleanPreferencesKey("has_account_pref")
    val CONTACT_ACCOUNT_FILTER_MODE = stringPreferencesKey("contact_account_filter_mode")
    val CONTACT_ACCOUNT_FILTER_KEYS = stringSetPreferencesKey("contact_account_filter_keys")
    val ENLARGED_CONTACT_PHOTO = booleanPreferencesKey("enlarged_contact_photo")
    val THEME_PACK_ID = stringPreferencesKey("theme_pack_id")
    val FESTIVE_BG_ENABLED = booleanPreferencesKey("festive_bg_enabled")
    val SNOWFALL_ENABLED = booleanPreferencesKey("snowfall_enabled")
    val GARLAND_ENABLED = booleanPreferencesKey("garland_enabled")
    val SMS_COMPOSE_WARNING_ENABLED = booleanPreferencesKey("sms_compose_warning_enabled")
    val SILENT_UNKNOWN_CALLERS_ENABLED = booleanPreferencesKey("silent_unknown_callers_enabled")
    val CAMERA_FLASH_BLOCK_ENABLED = booleanPreferencesKey("camera_flash_block_enabled")
    val SCREEN_LAYOUTS_JSON = stringPreferencesKey("screen_layouts_json")
    val LAST_SEEN_APP_VERSION = stringPreferencesKey("last_seen_app_version")
    val PENDING_UPDATE_VERSION = stringPreferencesKey("pending_update_version")
    val PENDING_UPDATE_NOTES = stringPreferencesKey("pending_update_notes")
  }

  val settingsFlow: Flow<UserSettings> = context.appDataStore.data
    .catch { err ->
      if (err is IOException) emit(emptyPreferences()) else throw err
    }
    .map { prefs ->
      val themeMode = runCatching {
        ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
      }.getOrDefault(ThemeMode.SYSTEM)
      val defaultSim = runCatching {
        DefaultSimPreference.valueOf(prefs[Keys.DEFAULT_SIM] ?: DefaultSimPreference.ASK.name)
      }.getOrDefault(DefaultSimPreference.ASK)
      val hasAccountPref = prefs[Keys.HAS_ACCOUNT_PREF] == true
      val savedFilterKeys = prefs[Keys.CONTACT_ACCOUNT_FILTER_KEYS]?.filter { it.isNotBlank() }?.toSet().orEmpty()
      val rawFilterMode = prefs[Keys.CONTACT_ACCOUNT_FILTER_MODE]
      val contactAccountFilter = when {
        rawFilterMode != null -> {
          val parsedMode = runCatching { ContactAccountFilterMode.valueOf(rawFilterMode) }
            .getOrDefault(ContactAccountFilterMode.NONE)
          when (parsedMode) {
            ContactAccountFilterMode.ALL -> ContactAccountFilter.All
            ContactAccountFilterMode.NONE -> ContactAccountFilter.None
            ContactAccountFilterMode.SELECTED -> ContactAccountFilter.selected(savedFilterKeys)
          }
        }
        savedFilterKeys.isNotEmpty() -> ContactAccountFilter.selected(savedFilterKeys)
        else -> ContactAccountFilter.None
      }
      UserSettings(
        themeMode = themeMode,
        defaultSim = defaultSim,
        preferredAccountName = if (hasAccountPref) prefs[Keys.PREFERRED_ACCOUNT_NAME] else null,
        preferredAccountType = if (hasAccountPref) prefs[Keys.PREFERRED_ACCOUNT_TYPE] else null,
        hasAccountPref = hasAccountPref,
        contactAccountFilter = contactAccountFilter,
        enlargedContactPhoto = prefs[Keys.ENLARGED_CONTACT_PHOTO] == true,
        themePackId = prefs[Keys.THEME_PACK_ID]?.takeIf { it.isNotBlank() } ?: BuiltinThemeIds.DEFAULT,
        festiveBackgroundEnabled = prefs[Keys.FESTIVE_BG_ENABLED] ?: true,
        snowfallEnabled = prefs[Keys.SNOWFALL_ENABLED] ?: true,
        garlandEnabled = prefs[Keys.GARLAND_ENABLED] ?: true,
        smsComposeWarningEnabled = prefs[Keys.SMS_COMPOSE_WARNING_ENABLED] ?: true,
        silentUnknownCallersEnabled = prefs[Keys.SILENT_UNKNOWN_CALLERS_ENABLED] ?: false,
        cameraFlashBlockEnabled = prefs[Keys.CAMERA_FLASH_BLOCK_ENABLED] ?: false,
      )
    }

  suspend fun setThemeMode(mode: ThemeMode) {
    context.appDataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun setDefaultSim(sim: DefaultSimPreference) {
    context.appDataStore.edit { it[Keys.DEFAULT_SIM] = sim.name }
  }

  suspend fun setPreferredAccount(accountName: String?, accountType: String?) {
    context.appDataStore.edit { prefs ->
      prefs[Keys.HAS_ACCOUNT_PREF] = true
      if (accountName != null && accountType != null) {
        prefs[Keys.PREFERRED_ACCOUNT_NAME] = accountName
        prefs[Keys.PREFERRED_ACCOUNT_TYPE] = accountType
      } else {
        prefs.remove(Keys.PREFERRED_ACCOUNT_NAME)
        prefs.remove(Keys.PREFERRED_ACCOUNT_TYPE)
      }
    }
  }

  suspend fun setContactAccountFilter(filter: ContactAccountFilter) {
    val cleanKeys = filter.selectedKeys.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    val effectiveMode = if (filter.mode == ContactAccountFilterMode.SELECTED && cleanKeys.isEmpty()) {
      ContactAccountFilterMode.NONE
    } else {
      filter.mode
    }
    context.appDataStore.edit { prefs ->
      prefs[Keys.CONTACT_ACCOUNT_FILTER_MODE] = effectiveMode.name
      if (effectiveMode == ContactAccountFilterMode.SELECTED) {
        prefs[Keys.CONTACT_ACCOUNT_FILTER_KEYS] = cleanKeys
      } else {
        prefs.remove(Keys.CONTACT_ACCOUNT_FILTER_KEYS)
      }
    }
  }

  suspend fun setEnlargedContactPhoto(enabled: Boolean) {
    context.appDataStore.edit { it[Keys.ENLARGED_CONTACT_PHOTO] = enabled }
  }

  suspend fun setThemePackId(packId: String) {
    context.appDataStore.edit { it[Keys.THEME_PACK_ID] = packId }
  }

  suspend fun setFestiveBackgroundEnabled(enabled: Boolean) {
    context.appDataStore.edit { it[Keys.FESTIVE_BG_ENABLED] = enabled }
  }

  suspend fun setSnowfallEnabled(enabled: Boolean) {
    context.appDataStore.edit { it[Keys.SNOWFALL_ENABLED] = enabled }
  }

  suspend fun setGarlandEnabled(enabled: Boolean) {
    context.appDataStore.edit { it[Keys.GARLAND_ENABLED] = enabled }
  }

  suspend fun setSmsComposeWarningEnabled(enabled: Boolean) {
    context.appDataStore.edit { it[Keys.SMS_COMPOSE_WARNING_ENABLED] = enabled }
  }

  suspend fun setSilentUnknownCallersEnabled(enabled: Boolean) {
    context.appDataStore.edit { it[Keys.SILENT_UNKNOWN_CALLERS_ENABLED] = enabled }
  }

  suspend fun setCameraFlashBlockEnabled(enabled: Boolean) {
    context.appDataStore.edit { it[Keys.CAMERA_FLASH_BLOCK_ENABLED] = enabled }
  }

  /** Reads legacy screen_layouts_json from DataStore before migrating into Room v8. */
  suspend fun readLegacyScreenLayoutsJson(): String? {
    val prefs = context.appDataStore.data
      .catch { err ->
        if (err is IOException) emit(emptyPreferences()) else throw err
      }
      .first()
    return prefs[Keys.SCREEN_LAYOUTS_JSON]?.takeIf { it.isNotBlank() }
  }

  /** Clears legacy screen_layouts_json only after Room v8 upsert has succeeded. */
  suspend fun clearLegacyScreenLayoutsJson() {
    context.appDataStore.edit { prefs ->
      prefs.remove(Keys.SCREEN_LAYOUTS_JSON)
    }
  }

  suspend fun readVersionTracking(): VersionTrackingState {
    val prefs = context.appDataStore.data
      .catch { err ->
        if (err is IOException) emit(emptyPreferences()) else throw err
      }
      .first()
    val nonUpgradeKeys = setOf(
      Keys.LAST_SEEN_APP_VERSION,
      Keys.PENDING_UPDATE_VERSION,
      Keys.PENDING_UPDATE_NOTES,
      Keys.CONTACT_ACCOUNT_FILTER_MODE,
      Keys.CONTACT_ACCOUNT_FILTER_KEYS,
    )
    return VersionTrackingState(
      lastSeenVersion = prefs[Keys.LAST_SEEN_APP_VERSION].orEmpty(),
      pendingUpdateVersion = prefs[Keys.PENDING_UPDATE_VERSION].orEmpty(),
      pendingUpdateNotes = prefs[Keys.PENDING_UPDATE_NOTES].orEmpty(),
      hasPriorSettings = prefs.asMap().keys.any { it !in nonUpgradeKeys },
    )
  }

  suspend fun savePendingUpdateNotes(version: String, notes: String) {
    context.appDataStore.edit { prefs ->
      prefs[Keys.PENDING_UPDATE_VERSION] = version
      prefs[Keys.PENDING_UPDATE_NOTES] = notes
    }
  }

  suspend fun markAppVersionSeen(version: String) {
    context.appDataStore.edit { prefs ->
      prefs[Keys.LAST_SEEN_APP_VERSION] = version
      prefs.remove(Keys.PENDING_UPDATE_VERSION)
      prefs.remove(Keys.PENDING_UPDATE_NOTES)
    }
  }
}
