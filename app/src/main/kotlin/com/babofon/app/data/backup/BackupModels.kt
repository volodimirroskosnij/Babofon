package com.babofon.app.data.backup

import androidx.compose.runtime.Immutable

data class BackupThreadMeta(
  val address: String,
  val isPinned: Boolean,
  val isArchived: Boolean,
  val preferredSimSlot: Int?,
)

data class BackupSettingsPayload(
  val themeMode: String,
  val defaultSim: String,
  val preferredAccountName: String?,
  val preferredAccountType: String?,
  val threadMeta: List<BackupThreadMeta>,
  val hasAccountPref: Boolean = preferredAccountName != null || preferredAccountType != null,
  val appLanguage: String? = null,
  val enlargedContactPhoto: Boolean = false,
  val themePackId: String? = null,
  val festiveBackgroundEnabled: Boolean = true,
  val snowfallEnabled: Boolean = true,
  val garlandEnabled: Boolean = true,
  val smsComposeWarningEnabled: Boolean = true,
  val silentUnknownCallersEnabled: Boolean = false,
  val cameraFlashBlockEnabled: Boolean = false,
  val screenLayoutsJson: String? = null,
  val contactAccountFilterMode: String? = null,
  val contactAccountFilterKeys: List<String> = emptyList(),
)

data class BackupSmsEntry(
  val address: String,
  val body: String,
  val date: Long,
  val type: Int,
  val read: Int,
  val status: Int,
  val simSlot: Int?,
)

data class BackupCallEntry(
  val number: String,
  val presentation: Int,
  val date: Long,
  val duration: Long,
  val type: Int,
  val cachedName: String?,
  val simSlot: Int?,
)

@Immutable
data class BackupExportSummary(
  val contactsCount: Int,
  val smsCount: Int,
  val callsCount: Int,
  val blockedCount: Int,
  val isEncrypted: Boolean = false,
)

@Immutable
data class BackupRestoreSummary(
  val contactsAdded: Int,
  val smsAdded: Int,
  val callsAdded: Int,
  val blockedAdded: Int,
  val duplicatesSkipped: Int,
  val localeNeedsRecreate: Boolean = false,
)
