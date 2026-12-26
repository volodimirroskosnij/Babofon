package com.babofon.app.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreModelsTest {

  @Test
  fun appLanguage_mapsExpectedBcp47Tags() {
    assertNull(AppLanguage.SYSTEM.tag)
    assertEquals("en", AppLanguage.ENGLISH.tag)
    assertEquals("uk", AppLanguage.UKRAINIAN.tag)
    assertEquals(3, AppLanguage.values().size)
  }

  @Test
  fun themeModeAndDefaultSimPreference_containAllSupportedOptions() {
    assertEquals(listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK), ThemeMode.values().toList())
    assertEquals(
      listOf(DefaultSimPreference.ASK, DefaultSimPreference.SIM_1, DefaultSimPreference.SIM_2),
      DefaultSimPreference.values().toList(),
    )
  }

  @Test
  fun callDirection_includesBlockedAndIgnoredStates() {
    val all = CallDirection.values().toSet()
    assertTrue(CallDirection.INCOMING in all)
    assertTrue(CallDirection.OUTGOING in all)
    assertTrue(CallDirection.MISSED in all)
    assertTrue(CallDirection.BLOCKED in all)
    assertTrue(CallDirection.IGNORED in all)
  }

  @Test
  fun uiModels_defaultsEqualityAndCopyWorkCleanly() {
    val fav = FavoriteContactUi(id = 1L, displayName = "Олена", phoneNumber = "+380671234567")
    assertNull(fav.photoUri)
    assertEquals(fav, FavoriteContactUi(1L, "Олена", "+380671234567", null))
    assertNotEquals(fav, fav.copy(photoUri = "content://photo/1"))

    val row = ContactRowUi(
      id = 2L,
      displayName = "Іван",
      phoneNumber = "+380501112233",
      sectionLetter = "І",
    )
    assertNull(row.primaryEmail)
    assertNull(row.photoUri)
    val withEmail = row.copy(primaryEmail = "ivan@example.com")
    assertEquals("ivan@example.com", withEmail.primaryEmail)
  }
}
