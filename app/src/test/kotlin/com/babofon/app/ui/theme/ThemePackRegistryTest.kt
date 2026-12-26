package com.babofon.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.babofon.app.core.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePackRegistryTest {

  @Test
  fun parseRemoteManifest_skipsDefaultOverrideAndParsesNewYearAndRemotePacks() {
    val json = """
      {
        "changelogUk": "• Додано Новий рік",
        "changelogEn": "• Added New Year",
        "themes": [
          { "id": "default", "titleEn": "Override" },
          {
            "id": "new_year",
            "titleEn": "New Year",
            "titleUk": "Новий рік",
            "usesNewYearLogo": true,
            "isFestive": true,
            "forceDark": true
          },
          {
            "id": "frost_emerald",
            "titleEn": "Frosty Pine",
            "titleUk": "Морозна ялинка",
            "primaryLight": "#146C52",
            "primaryDark": "#76DFB8",
            "usesNewYearLogo": true,
            "isFestive": true,
            "forceDark": false
          }
        ]
      }
    """.trimIndent()

    val manifest = ThemePackRegistry.parseRemoteManifest(json)
    assertEquals("• Додано Новий рік", manifest.changelogUk)
    assertEquals("• Added New Year", manifest.changelogEn)
    assertEquals(2, manifest.packs.size)
    assertEquals("new_year", manifest.packs[0].id)
    assertTrue(manifest.packs[0].forceDark)
    assertEquals("frost_emerald", manifest.packs[1].id)
    assertEquals("Морозна ялинка", manifest.packs[1].titleUk)
    assertFalse(manifest.packs[1].forceDark)
    assertTrue(manifest.packs[1].usesNewYearLogo)
  }

  @Test
  fun parseRemoteManifest_appliesFallbackTitlesDescriptionsAndForceDarkDefaults() {
    val json = """
      {
        "themes": [
          "bad-entry",
          { "id": "" },
          { "id": "new_year" },
          { "id": "autumn_gold", "titleEn": "Autumn Gold", "descriptionEn": "Warm tones" }
        ]
      }
    """.trimIndent()
    val packs = ThemePackRegistry.parseRemotePacks(json)
    assertEquals(2, packs.size)
    // new_year defaults forceDark = true, titleEn/Uk fallback to id
    assertEquals("new_year", packs[0].titleEn)
    assertEquals("new_year", packs[0].titleUk)
    assertTrue(packs[0].forceDark)
    // other packs default forceDark = false, titleUk/descUk fallback to En
    assertEquals("Autumn Gold", packs[1].titleUk)
    assertEquals("Warm tones", packs[1].descriptionUk)
    assertFalse(packs[1].forceDark)
  }

  @Test
  fun resolve_rejectsNegativeAndMalformedHexStringsFallingBackSafely() {
    // Regression test for Bug F5: "-12345" (length 6) and "-1234567" (length 8) must be rejected.
    val remote = ThemePackRegistry.parseRemotePacks(
      """
      {
        "themes": [
          {
            "id": "bad_hex_pack",
            "primaryLight": "-12345",
            "primaryDark": "-1234567",
            "secondaryLight": "#GGGGGG",
            "backgroundDark": "80112233",
            "frostGlowLight": "#40AABBCC",
            "snowColorDark": "DDEEFF"
          }
        ]
      }
      """.trimIndent(),
    )
    val resolved = ThemePackRegistry.resolve("bad_hex_pack", remote, lightColorScheme(), darkColorScheme())
    assertEquals(NewYearLightColorScheme.primary, resolved.lightScheme.primary)
    assertEquals(NewYearDarkColorScheme.primary, resolved.darkScheme.primary)
    assertEquals(NewYearLightColorScheme.secondary, resolved.lightScheme.secondary)
    // Valid 8-digit ARGB & 6-digit bare hex still parse accurately
    assertEquals(Color(0x80112233L), resolved.darkScheme.background)
    assertEquals(Color(0x40AABBCCL), resolved.frostGlowLight)
    assertEquals(Color(0xFFDDEEFFL), resolved.snowColorDark)
  }

  @Test
  fun resolve_selectsBuiltinDefaultRemotePackOrFallbackGracefully() {
    val defLight = lightColorScheme()
    val defDark = darkColorScheme()
    val remote = ThemePackRegistry.parseRemotePacks(
      """{"themes":[{"id":"new_year","titleEn":"New Year","titleUk":"Новий рік","usesNewYearLogo":true,"isFestive":true,"forceDark":true}]}""",
    )

    val defResolved = ThemePackRegistry.resolve(BuiltinThemeIds.DEFAULT, remote, defLight, defDark)
    assertFalse(defResolved.usesNewYearLogo)
    assertFalse(defResolved.isFestive)
    assertEquals(Color.Transparent, defResolved.frostGlowDark)

    val nyResolved = ThemePackRegistry.resolve("new_year", remote, defLight, defDark)
    assertEquals("new_year", nyResolved.id)
    assertTrue(nyResolved.usesNewYearLogo)
    assertTrue(nyResolved.isFestive)

    val missingRemote = ThemePackRegistry.resolve("unknown_pack", remote, defLight, defDark)
    assertEquals(BuiltinThemeIds.DEFAULT, missingRemote.id)
  }

  @Test
  fun resolveEffectiveDarkTheme_forcesDarkOnlyForForceDarkPacksAndFollowsModeOtherwise() {
    val remote = ThemePackRegistry.parseRemotePacks(
      """{"themes":[{"id":"new_year","forceDark":true},{"id":"frost_emerald","forceDark":false}]}""",
    )

    assertTrue(ThemePackRegistry.isDarkThemeForced("new_year", remote))
    assertFalse(ThemePackRegistry.isDarkThemeForced("frost_emerald", remote))
    assertFalse(ThemePackRegistry.isDarkThemeForced(BuiltinThemeIds.DEFAULT, remote))

    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.LIGHT, systemIsDark = false, "new_year", remote))
    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.SYSTEM, systemIsDark = false, "new_year", remote))

    assertFalse(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.LIGHT, systemIsDark = true, "frost_emerald", remote))
    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.DARK, systemIsDark = false, "frost_emerald", remote))
    assertFalse(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.LIGHT, systemIsDark = true, BuiltinThemeIds.DEFAULT, remote))
    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.DARK, systemIsDark = false, BuiltinThemeIds.DEFAULT, remote))
    assertTrue(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.SYSTEM, systemIsDark = true, BuiltinThemeIds.DEFAULT, remote))
    assertFalse(ThemePackRegistry.resolveEffectiveDarkTheme(ThemeMode.SYSTEM, systemIsDark = false, BuiltinThemeIds.DEFAULT, remote))
  }

  @Test
  fun resolveActivePackTitle_handlesBuiltinAndLocalizedRemotePacks() {
    val remote = ThemePackRegistry.parseRemotePacks(
      """{"themes":[{"id":"new_year","titleEn":"New Year","titleUk":"Новий рік"}]}""",
    )
    assertEquals("Стандартна", ThemePackRegistry.resolveActivePackTitle(BuiltinThemeIds.DEFAULT, remote, "Стандартна", true))
    assertEquals("Новий рік", ThemePackRegistry.resolveActivePackTitle("new_year", remote, "Стандартна", true))
    assertEquals("New Year", ThemePackRegistry.resolveActivePackTitle("new_year", remote, "Standard", false))
    assertEquals("Standard", ThemePackRegistry.resolveActivePackTitle("missing", remote, "Standard", false))
  }

  @Test
  fun parseRemoteManifestOrNull_rejectsMalformedJsonAndMissingThemesArray() {
    assertNull(ThemePackRegistry.parseRemoteManifestOrNull("<html>error</html>"))
    assertNull(ThemePackRegistry.parseRemoteManifestOrNull("""{"changelogEn":"Hi"}"""))
    assertEquals(
      0,
      ThemePackRegistry.parseRemoteManifestOrNull("""{"themes":[{"id":"p1","descriptionUk":null}]}""")?.packs?.first()?.descriptionUk?.length,
    )
  }

  @Test
  fun resolve_derivesNonRedContainersForNonNewYearRemotePacks() {
    val remote = ThemePackRegistry.parseRemotePacks(
      """
      {
        "themes": [
          {
            "id": "frost_emerald",
            "primaryLight": "#146C52",
            "primaryDark": "#76DFB8",
            "secondaryLight": "#B7242A",
            "secondaryDark": "#FF8884",
            "backgroundDark": "#091815",
            "surfaceVariantDark": "#122A25"
          }
        ]
      }
      """.trimIndent(),
    )
    val resolved = ThemePackRegistry.resolve("frost_emerald", remote, lightColorScheme(), darkColorScheme())
    assertNotEquals(NewYearDarkColorScheme.primaryContainer, resolved.darkScheme.primaryContainer)
    assertNotEquals(Color(0xFF56060C), resolved.darkScheme.onPrimary)
  }
}
