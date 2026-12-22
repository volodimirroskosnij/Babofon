package com.babofon.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.babofon.app.core.model.ThemeMode
import org.json.JSONObject

object BuiltinThemeIds {
  const val DEFAULT = "default"
}

@Immutable
data class BabofonBrandState(
  val useNewYearLogo: Boolean = false,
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

  private fun JSONObject.optCleanString(key: String, fallback: String = ""): String =
    if (isNull(key)) fallback else optString(key).trim().ifBlank { fallback }

  private fun contrastOn(bg: Color): Color =
    if (bg.luminance() > 0.36f) Color(0xFF0A1D17) else Color(0xFFFFFFFF)

  fun parseRemoteManifestOrNull(jsonRaw: String): RemoteManifestData? = runCatching {
    val root = JSONObject(jsonRaw)
    val changelogEn = root.optCleanString("changelogEn")
    val changelogUk = root.optCleanString("changelogUk")
    val arr = root.optJSONArray("themes") ?: return@runCatching null
    val packs = buildList(arr.length()) {
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val id = obj.optCleanString("id")
        if (id.isEmpty() || id == BuiltinThemeIds.DEFAULT) continue
        val titleEn = obj.optCleanString("titleEn", id)
        val descEn = obj.optCleanString("descriptionEn")
        add(
          RemoteThemePack(
            id = id,
            titleEn = titleEn,
            titleUk = obj.optCleanString("titleUk", titleEn),
            descriptionEn = descEn,
            descriptionUk = obj.optCleanString("descriptionUk", descEn),
            primaryLightHex = obj.optCleanString("primaryLight", "#B7242A"),
            primaryDarkHex = obj.optCleanString("primaryDark", "#FF8884"),
            secondaryLightHex = obj.optCleanString("secondaryLight", "#1D6B52"),
            secondaryDarkHex = obj.optCleanString("secondaryDark", "#83D9B8"),
            backgroundLightHex = obj.optCleanString("backgroundLight", "#F3F8FF"),
            backgroundDarkHex = obj.optCleanString("backgroundDark", "#0B1420"),
            surfaceVariantLightHex = obj.optCleanString("surfaceVariantLight", "#DFEBFA"),
            surfaceVariantDarkHex = obj.optCleanString("surfaceVariantDark", "#19283B"),
            tertiaryHex = obj.optCleanString("tertiary", "#F4C55E"),
            frostGlowLightHex = obj.optCleanString("frostGlowLight"),
            frostGlowDarkHex = obj.optCleanString("frostGlowDark"),
            snowColorLightHex = obj.optCleanString("snowColorLight"),
            snowColorDarkHex = obj.optCleanString("snowColorDark"),
            usesNewYearLogo = obj.optBoolean("usesNewYearLogo", true),
            isFestive = obj.optBoolean("isFestive", true),
            forceDark = obj.optBoolean("forceDark", id == "new_year"),
          ),
        )
      }
    }
    RemoteManifestData(packs = packs, changelogEn = changelogEn, changelogUk = changelogUk)
  }.getOrNull()

  fun parseRemoteManifest(jsonRaw: String): RemoteManifestData =
    parseRemoteManifestOrNull(jsonRaw) ?: RemoteManifestData()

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

      val isClassicNewYear = remote.id == "new_year"
      val resolvedLight = if (isClassicNewYear) {
        NewYearLightColorScheme.copy(
          primary = primLight,
          secondary = secLight,
          secondaryContainer = varLight,
          background = bgLight,
          surface = bgLight,
          surfaceVariant = varLight,
          tertiary = tert,
        )
      } else {
        val primContainerLight = lerp(Color.White, primLight, 0.16f)
        val secContainerLight = lerp(Color.White, secLight, 0.14f)
        val tertContainerLight = lerp(Color.White, tert, 0.22f)
        NewYearLightColorScheme.copy(
          primary = primLight,
          onPrimary = contrastOn(primLight),
          primaryContainer = primContainerLight,
          onPrimaryContainer = lerp(Color.Black, primLight, 0.55f),
          secondary = secLight,
          onSecondary = contrastOn(secLight),
          secondaryContainer = secContainerLight,
          onSecondaryContainer = lerp(Color.Black, secLight, 0.55f),
          background = bgLight,
          surface = bgLight,
          surfaceVariant = varLight,
          onSurfaceVariant = lerp(Color.Black, varLight, 0.35f),
          tertiary = tert,
          onTertiary = contrastOn(tert),
          tertiaryContainer = tertContainerLight,
          onTertiaryContainer = lerp(Color.Black, tert, 0.55f),
          inversePrimary = primDark,
        )
      }
      val resolvedDark = if (isClassicNewYear) {
        NewYearDarkColorScheme.copy(
          primary = primDark,
          secondary = secDark,
          secondaryContainer = varDark,
          background = bgDark,
          surface = bgDark,
          surfaceVariant = varDark,
          tertiary = tert,
        )
      } else {
        val primContainerDark = lerp(bgDark, primDark, 0.25f)
        val secContainerDark = lerp(bgDark, secDark, 0.22f)
        val tertContainerDark = lerp(bgDark, tert, 0.26f)
        NewYearDarkColorScheme.copy(
          primary = primDark,
          onPrimary = contrastOn(primDark),
          primaryContainer = primContainerDark,
          onPrimaryContainer = lerp(Color.White, primDark, 0.2f),
          secondary = secDark,
          onSecondary = contrastOn(secDark),
          secondaryContainer = secContainerDark,
          onSecondaryContainer = lerp(Color.White, secDark, 0.2f),
          background = bgDark,
          surface = bgDark,
          surfaceVariant = varDark,
          onSurfaceVariant = lerp(Color.White, varDark, 0.3f),
          tertiary = tert,
          onTertiary = contrastOn(tert),
          tertiaryContainer = tertContainerDark,
          onTertiaryContainer = lerp(Color.White, tert, 0.2f),
          inversePrimary = primLight,
        )
      }

      return ResolvedThemePack(
        id = remote.id,
        usesNewYearLogo = remote.usesNewYearLogo,
        isFestive = remote.isFestive,
        lightScheme = resolvedLight,
        darkScheme = resolvedDark,
        frostGlowLight = glowLight,
        frostGlowDark = glowDark,
        snowColorLight = snowLight,
        snowColorDark = snowDark,
      )
    }

    return ResolvedThemePack(
      id = BuiltinThemeIds.DEFAULT,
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
