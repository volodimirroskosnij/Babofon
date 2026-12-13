package com.babofon.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.babofon.app.core.model.ThemeMode
import org.json.JSONArray
import org.json.JSONObject

object BuiltinThemeIds {
  const val DEFAULT = "default"
}

@Immutable
data class BabofonBrandState(
  val themePackId: String = BuiltinThemeIds.DEFAULT,
  val useNewYearLogo: Boolean = false,
  val festiveBackground: Boolean = true,
  val snowfall: Boolean = true,
  val garland: Boolean = true,
)

val LocalBabofonThemeBrand = staticCompositionLocalOf { BabofonBrandState() }

@Immutable
data class RemoteThemePack(
  val id: String,
  val titleEn: String,
  val titleUk: String,
  val descriptionEn: String,
  val descriptionUk: String,
  val primaryLightHex: String,
  val primaryDarkHex: String,
  val secondaryLightHex: String,
  val secondaryDarkHex: String,
  val backgroundLightHex: String,
  val backgroundDarkHex: String,
  val surfaceVariantLightHex: String,
  val surfaceVariantDarkHex: String,
  val tertiaryHex: String,
  val frostGlowLightHex: String = "",
  val frostGlowDarkHex: String = "",
  val snowColorLightHex: String = "",
  val snowColorDarkHex: String = "",
  val usesNewYearLogo: Boolean = true,
  val isFestive: Boolean = true,
  val forceDark: Boolean = false,
)

@Immutable
data class RemoteManifestData(
  val packs: List<RemoteThemePack> = emptyList(),
  val changelogEn: String = "",
  val changelogUk: String = "",
)

@Immutable
data class ResolvedThemePack(
  val id: String,
  val isBuiltin: Boolean,
  val usesNewYearLogo: Boolean,
  val isFestive: Boolean,
  val lightScheme: ColorScheme,
  val darkScheme: ColorScheme,
  val frostGlowLight: Color,
  val frostGlowDark: Color,
  val snowColorLight: Color,
  val snowColorDark: Color,
)

val NewYearLightColorScheme = lightColorScheme(
  primary = Color(0xFFB7242A),
  onPrimary = Color(0xFFFFFFFF),
  primaryContainer = Color(0xFFFFDAD6),
  onPrimaryContainer = Color(0xFF410006),
  secondary = Color(0xFF1D6B52),
  onSecondary = Color(0xFFFFFFFF),
  secondaryContainer = Color(0xFFD6F1E5),
  onSecondaryContainer = Color(0xFF063223),
  tertiary = Color(0xFFB37A12),
  onTertiary = Color(0xFFFFFFFF),
  tertiaryContainer = Color(0xFFFFE5AE),
  onTertiaryContainer = Color(0xFF392300),
  error = errorLight,
  onError = onErrorLight,
  errorContainer = errorContainerLight,
  onErrorContainer = onErrorContainerLight,
  background = Color(0xFFF3F8FF),
  onBackground = Color(0xFF131C26),
  surface = Color(0xFFF3F8FF),
  onSurface = Color(0xFF131C26),
  surfaceVariant = Color(0xFFDFEBFA),
  onSurfaceVariant = Color(0xFF3A495B),
  outline = Color(0xFF6B7B8F),
  outlineVariant = Color(0xFFC2D3E6),
  scrim = scrimLight,
  inverseSurface = Color(0xFF28323D),
  inverseOnSurface = Color(0xFFECF2F9),
  inversePrimary = Color(0xFFFFB3B0),
)

val NewYearDarkColorScheme = darkColorScheme(
  primary = Color(0xFFFF8884),
  onPrimary = Color(0xFF56060C),
  primaryContainer = Color(0xFF641D24),
  onPrimaryContainer = Color(0xFFFFDAD8),
  secondary = Color(0xFF83D9B8),
  onSecondary = Color(0xFF003828),
  secondaryContainer = Color(0xFF184A3A),
  onSecondaryContainer = Color(0xFFC6F5E0),
  tertiary = Color(0xFFF4C55E),
  onTertiary = Color(0xFF3F2A00),
  tertiaryContainer = Color(0xFF5A3F00),
  onTertiaryContainer = Color(0xFFFFE6AE),
  error = errorDark,
  onError = onErrorDark,
  errorContainer = errorContainerDark,
  onErrorContainer = onErrorContainerDark,
  background = Color(0xFF0B1420),
  onBackground = Color(0xFFE4ECF7),
  surface = Color(0xFF0B1420),
  onSurface = Color(0xFFE4ECF7),
  surfaceVariant = Color(0xFF19283B),
  onSurfaceVariant = Color(0xFFB5C7DC),
  outline = Color(0xFF7D90A8),
  outlineVariant = Color(0xFF27394F),
  scrim = scrimDark,
  inverseSurface = Color(0xFFE4ECF7),
  inverseOnSurface = Color(0xFF1D2834),
  inversePrimary = Color(0xFFB7242A),
)

object ThemePackRegistry {
  fun isDarkThemeForced(themePackId: String, remotePacks: List<RemoteThemePack> = emptyList()): Boolean =
    themePackId != BuiltinThemeIds.DEFAULT &&
      remotePacks.firstOrNull { it.id == themePackId }?.forceDark == true

  fun resolveEffectiveDarkTheme(
    themeMode: ThemeMode,
    systemIsDark: Boolean,
    themePackId: String,
    remotePacks: List<RemoteThemePack> = emptyList(),
  ): Boolean = if (isDarkThemeForced(themePackId, remotePacks)) {
    true
  } else {
    when (themeMode) {
      ThemeMode.SYSTEM -> systemIsDark
      ThemeMode.LIGHT -> false
      ThemeMode.DARK -> true
    }
  }

  fun resolveActivePackTitle(
    themePackId: String,
    remotePacks: List<RemoteThemePack>,
    defaultTitle: String,
    isUkrainian: Boolean,
  ): String = if (themePackId == BuiltinThemeIds.DEFAULT) {
    defaultTitle
  } else {
    val pack = remotePacks.firstOrNull { it.id == themePackId }
    if (pack != null) {
      if (isUkrainian) pack.titleUk else pack.titleEn
    } else {
      defaultTitle
    }
  }

  fun parseRemoteManifest(jsonRaw: String): RemoteManifestData = runCatching {
    val root = JSONObject(jsonRaw)
    val changelogEn = root.optString("changelogEn").trim()
    val changelogUk = root.optString("changelogUk").trim()
    val arr = root.optJSONArray("themes") ?: JSONArray()
    val packs = buildList(arr.length()) {
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val id = obj.optString("id").trim()
        if (id.isEmpty() || id == BuiltinThemeIds.DEFAULT) continue
        add(
          RemoteThemePack(
            id = id,
            titleEn = obj.optString("titleEn").ifBlank { id },
            titleUk = obj.optString("titleUk").ifBlank { obj.optString("titleEn").ifBlank { id } },
            descriptionEn = obj.optString("descriptionEn"),
            descriptionUk = obj.optString("descriptionUk").ifBlank { obj.optString("descriptionEn") },
            primaryLightHex = obj.optString("primaryLight", "#B7242A"),
            primaryDarkHex = obj.optString("primaryDark", "#FF8884"),
            secondaryLightHex = obj.optString("secondaryLight", "#1D6B52"),
            secondaryDarkHex = obj.optString("secondaryDark", "#83D9B8"),
            backgroundLightHex = obj.optString("backgroundLight", "#F3F8FF"),
            backgroundDarkHex = obj.optString("backgroundDark", "#0B1420"),
            surfaceVariantLightHex = obj.optString("surfaceVariantLight", "#DFEBFA"),
            surfaceVariantDarkHex = obj.optString("surfaceVariantDark", "#19283B"),
            tertiaryHex = obj.optString("tertiary", "#F4C55E"),
            frostGlowLightHex = obj.optString("frostGlowLight"),
            frostGlowDarkHex = obj.optString("frostGlowDark"),
            snowColorLightHex = obj.optString("snowColorLight"),
            snowColorDarkHex = obj.optString("snowColorDark"),
            usesNewYearLogo = obj.optBoolean("usesNewYearLogo", true),
            isFestive = obj.optBoolean("isFestive", true),
            forceDark = obj.optBoolean("forceDark", id == "new_year"),
          ),
        )
      }
    }
    RemoteManifestData(packs = packs, changelogEn = changelogEn, changelogUk = changelogUk)
  }.getOrDefault(RemoteManifestData())

  fun parseRemotePacks(jsonRaw: String): List<RemoteThemePack> =
    parseRemoteManifest(jsonRaw).packs

  fun resolve(
    themePackId: String,
    remotePacks: List<RemoteThemePack>,
    defaultLight: ColorScheme,
    defaultDark: ColorScheme,
  ): ResolvedThemePack {
    if (themePackId == BuiltinThemeIds.DEFAULT) {
      return ResolvedThemePack(
        id = BuiltinThemeIds.DEFAULT,
        isBuiltin = true,
        usesNewYearLogo = false,
        isFestive = false,
        lightScheme = defaultLight,
        darkScheme = defaultDark,
        frostGlowLight = Color.Transparent,
        frostGlowDark = Color.Transparent,
        snowColorLight = Color.Transparent,
        snowColorDark = Color.Transparent,
      )
    }

    val remote = remotePacks.firstOrNull { it.id == themePackId }
    if (remote != null) {
      val primLight = parseHexColor(remote.primaryLightHex, NewYearLightColorScheme.primary)
      val primDark = parseHexColor(remote.primaryDarkHex, NewYearDarkColorScheme.primary)
      val secLight = parseHexColor(remote.secondaryLightHex, NewYearLightColorScheme.secondary)
      val secDark = parseHexColor(remote.secondaryDarkHex, NewYearDarkColorScheme.secondary)
      val bgLight = parseHexColor(remote.backgroundLightHex, NewYearLightColorScheme.background)
      val bgDark = parseHexColor(remote.backgroundDarkHex, NewYearDarkColorScheme.background)
      val varLight = parseHexColor(remote.surfaceVariantLightHex, NewYearLightColorScheme.surfaceVariant)
      val varDark = parseHexColor(remote.surfaceVariantDarkHex, NewYearDarkColorScheme.surfaceVariant)
      val tert = parseHexColor(remote.tertiaryHex, NewYearDarkColorScheme.tertiary)
      val glowLight = parseOptionalHexColor(remote.frostGlowLightHex) ?: primLight.copy(alpha = 0.5f)
      val glowDark = parseOptionalHexColor(remote.frostGlowDarkHex) ?: primDark.copy(alpha = 0.5f)
      val snowLight = parseOptionalHexColor(remote.snowColorLightHex) ?: primLight
      val snowDark = parseOptionalHexColor(remote.snowColorDarkHex) ?: Color.White

      return ResolvedThemePack(
        id = remote.id,
        isBuiltin = false,
        usesNewYearLogo = remote.usesNewYearLogo,
        isFestive = remote.isFestive,
        lightScheme = NewYearLightColorScheme.copy(
          primary = primLight,
          secondary = secLight,
          secondaryContainer = varLight,
          background = bgLight,
          surface = bgLight,
          surfaceVariant = varLight,
          tertiary = tert,
        ),
        darkScheme = NewYearDarkColorScheme.copy(
          primary = primDark,
          secondary = secDark,
          secondaryContainer = varDark,
          background = bgDark,
          surface = bgDark,
          surfaceVariant = varDark,
          tertiary = tert,
        ),
        frostGlowLight = glowLight,
        frostGlowDark = glowDark,
        snowColorLight = snowLight,
        snowColorDark = snowDark,
      )
    }

    return ResolvedThemePack(
      id = BuiltinThemeIds.DEFAULT,
      isBuiltin = true,
      usesNewYearLogo = false,
      isFestive = false,
      lightScheme = defaultLight,
      darkScheme = defaultDark,
      frostGlowLight = Color.Transparent,
      frostGlowDark = Color.Transparent,
      snowColorLight = Color.Transparent,
      snowColorDark = Color.Transparent,
    )
  }

  private fun parseOptionalHexColor(hex: String): Color? {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6 && clean.length != 8) return null
    val parsed = clean.toLongOrNull(16) ?: return null
    return when (clean.length) {
      6 -> Color(0xFF000000L or parsed)
      8 -> Color(parsed)
      else -> null
    }
  }

  private fun parseHexColor(hex: String, fallback: Color): Color = runCatching {
    val clean = hex.trim().removePrefix("#")
    val parsed = clean.toLong(16)
    when (clean.length) {
      6 -> Color(0xFF000000L or parsed)
      8 -> Color(parsed)
      else -> fallback
    }
  }.getOrDefault(fallback)
}
