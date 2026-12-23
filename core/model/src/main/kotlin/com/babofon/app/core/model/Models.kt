package com.babofon.app.core.model

enum class ThemeMode {
  SYSTEM,
  LIGHT,
  DARK,
}

enum class DefaultSimPreference {
  ASK,
  SIM_1,
  SIM_2,
}

enum class AppLanguage(val tag: String?) {
  SYSTEM(null),
  ENGLISH("en"),
  UKRAINIAN("uk"),
}

enum class CallDirection {
  INCOMING,
  OUTGOING,
  MISSED,
  BLOCKED,
  IGNORED,
}

data class FavoriteContactUi(
  val id: Long,
  val displayName: String,
  val phoneNumber: String,
  val photoUri: String? = null,
)

data class ContactRowUi(
  val id: Long,
  val displayName: String,
  val phoneNumber: String,
  val primaryEmail: String? = null,
  val sectionLetter: String,
  val photoUri: String? = null,
)
