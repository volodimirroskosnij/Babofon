package com.babofon.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.babofon.app.core.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePackRegistryTest {

  @Test
  fun parseRemotePacks_skipsBuiltinOverridesAndParsesValidPacks() {
    val json = """
      {
        "themes": [
          { "id": "default", "titleEn": "Override" },
          {
            "id": "frost_emerald",
            "titleEn": "Frosty Pine",
            "titleUk": "Морозна ялинка",
            "primaryLight": "#146C52",
            "primaryDark": "#76DFB8",
            "usesNewYearLogo": true,
            "isFestive": true
          }
        ]
      }
    """.trimIndent()

    val packs = ThemePackRegistry.parseRemotePacks(json)
    assertEquals(1, packs.size)
    assertEquals("frost_emerald", packs.first().id)
    assertEquals("Морозна ялинка", packs.first().titleUk)
    assertTrue(packs.first().usesNewYearLogo)
  }

  @Test
  fun resolve_selectsBuiltinDefaultNewYearOrFallbackGracefully() {
    val defLight = lightColorScheme()
    val defDark = darkColorScheme()

    val defResolved = ThemePackRegistry.resolve(BuiltinThemeIds.DEFAULT, emptyList(), defLight, defDark)
    assertFalse(defResolved.usesNewYearLogo)
    assertFalse(defResolved.isFestive)

    val nyResolved = ThemePackRegistry.resolve(BuiltinThemeIds.NEW_YEAR, emptyList(), defLight, defDark)
    assertTrue(nyResolved.usesNewYearLogo)
    assertTrue(nyResolved.isFestive)

    val missingRemote = ThemePackRegistry.resolve("unknown_pack", emptyList(), defLight, defDark)
    assertEquals(BuiltinThemeIds.DEFAULT, missingRemote.id)
  }

  @Test
  fun resolveEffectiveDarkTheme_forcesDarkForNewYearAndFollowsModeForDefault() {
    assertTrue(ThemePackRegistry.isDarkThemeForced(BuiltinThemeIds.NEW_YEAR))
    assertFalse(ThemePackRegistry.isDarkThemeForced(BuiltinThemeIds.DEFAULT))

    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.LIGHT, systemIsDark = false, BuiltinThemeIds.NEW_YEAR))
    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.SYSTEM, systemIsDark = false, BuiltinThemeIds.NEW_YEAR))

    assertFalse(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.LIGHT, systemIsDark = true, BuiltinThemeIds.DEFAULT))
    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.DARK, systemIsDark = false, BuiltinThemeIds.DEFAULT))
    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.SYSTEM, systemIsDark = true, BuiltinThemeIds.DEFAULT))
    assertFalse(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.SYSTEM, systemIsDark = false, BuiltinThemeIds.DEFAULT))
  }

  @Test
  fun resolveActivePackTitle_handlesBuiltinAndLocalizedRemotePacks() {
    val remote = ThemePackRegistry.parseRemotePacks(
      """{"themes":[{"id":"custom_winter","titleEn":"Winter","titleUk":"Зима"}]}""",
    )
    assertEquals("Стандартна", ThemePackRegistry.resolveActivePackTitle(BuiltinThemeIds.DEFAULT, remote, "Стандартна", "Новий рік", true))
    assertEquals("Новий рік", ThemePackRegistry.resolveActivePackTitle(BuiltinThemeIds.NEW_YEAR, remote, "Стандартна", "Новий рік", true))
    assertEquals("Зима", ThemePackRegistry.resolveActivePackTitle("custom_winter", remote, "Стандартна", "Новий рік", true))
    assertEquals("Winter", ThemePackRegistry.resolveActivePackTitle("custom_winter", remote, "Standard", "New Year", false))
    assertEquals("Standard", ThemePackRegistry.resolveActivePackTitle("missing", remote, "Standard", "New Year", false))
  }
}
