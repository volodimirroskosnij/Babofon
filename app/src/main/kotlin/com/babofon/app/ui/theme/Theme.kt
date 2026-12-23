package com.babofon.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.babofon.app.core.common.findActivity
import com.babofon.app.core.model.ThemeMode

private val DarkColorScheme = darkColorScheme(
  primary = primaryDark,
  onPrimary = onPrimaryDark,
  primaryContainer = primaryContainerDark,
  onPrimaryContainer = onPrimaryContainerDark,
  secondary = secondaryDark,
  onSecondary = onSecondaryDark,
  secondaryContainer = secondaryContainerDark,
  onSecondaryContainer = onSecondaryContainerDark,
  tertiary = tertiaryDark,
  onTertiary = onTertiaryDark,
  tertiaryContainer = tertiaryContainerDark,
  onTertiaryContainer = onTertiaryContainerDark,
  error = errorDark,
  onError = onErrorDark,
  errorContainer = errorContainerDark,
  onErrorContainer = onErrorContainerDark,
  background = backgroundDark,
  onBackground = onBackgroundDark,
  surface = surfaceDark,
  onSurface = onSurfaceDark,
  surfaceVariant = surfaceVariantDark,
  onSurfaceVariant = onSurfaceVariantDark,
  outline = outlineDark,
  outlineVariant = outlineVariantDark,
  scrim = scrimDark,
  inverseSurface = inverseSurfaceDark,
  inverseOnSurface = inverseOnSurfaceDark,
  inversePrimary = inversePrimaryDark,
)

private val LightColorScheme = lightColorScheme(
  primary = primaryLight,
  onPrimary = onPrimaryLight,
  primaryContainer = primaryContainerLight,
  onPrimaryContainer = onPrimaryContainerLight,
  secondary = secondaryLight,
  onSecondary = onSecondaryLight,
  secondaryContainer = secondaryContainerLight,
  onSecondaryContainer = onSecondaryContainerLight,
  tertiary = tertiaryLight,
  onTertiary = onTertiaryLight,
  tertiaryContainer = tertiaryContainerLight,
  onTertiaryContainer = onTertiaryContainerLight,
  error = errorLight,
  onError = onErrorLight,
  errorContainer = errorContainerLight,
  onErrorContainer = onErrorContainerLight,
  background = backgroundLight,
  onBackground = onBackgroundLight,
  surface = surfaceLight,
  onSurface = onSurfaceLight,
  surfaceVariant = surfaceVariantLight,
  onSurfaceVariant = onSurfaceVariantLight,
  outline = outlineLight,
  outlineVariant = outlineVariantLight,
  scrim = scrimLight,
  inverseSurface = inverseSurfaceLight,
  inverseOnSurface = inverseOnSurfaceLight,
  inversePrimary = inversePrimaryLight,
)

@Composable
fun BabofonTheme(
  themeMode: ThemeMode = ThemeMode.SYSTEM,
  themePackId: String = BuiltinThemeIds.DEFAULT,
  remotePacks: List<RemoteThemePack> = emptyList(),
  festiveBackgroundEnabled: Boolean = true,
  snowfallEnabled: Boolean = true,
  garlandEnabled: Boolean = true,
  compactEffects: Boolean = false,
  manageSystemBars: Boolean = true,
  renderAmbientEffects: Boolean = true,
  content: @Composable () -> Unit,
) {
  val darkTheme = ThemePackRegistry.resolveEffectiveDarkTheme(
    themeMode = themeMode,
    systemIsDark = isSystemInDarkTheme(),
    themePackId = themePackId,
    remotePacks = remotePacks,
  )

  val resolvedPack = ThemePackRegistry.resolve(
    themePackId = themePackId,
    remotePacks = remotePacks,
    defaultLight = LightColorScheme,
    defaultDark = DarkColorScheme,
  )
  val colorScheme = if (darkTheme) resolvedPack.darkScheme else resolvedPack.lightScheme
  val brandState = BabofonBrandState(
    useNewYearLogo = resolvedPack.usesNewYearLogo,
  )

  val view = LocalView.current
  if (!view.isInEditMode && manageSystemBars) {
    SideEffect {
      val window = view.context.findActivity()?.window ?: return@SideEffect
      val controller = WindowCompat.getInsetsController(window, view)
      controller.isAppearanceLightStatusBars = !darkTheme
      controller.isAppearanceLightNavigationBars = !darkTheme
    }
  }

  CompositionLocalProvider(LocalBabofonThemeBrand provides brandState) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = Typography,
    ) {
      if (renderAmbientEffects) {
        Box(modifier = Modifier.fillMaxSize()) {
          content()
          FestiveBackgroundDecor(
            glowColor = if (darkTheme) resolvedPack.frostGlowDark else resolvedPack.frostGlowLight,
            isDarkTheme = darkTheme,
            enabled = resolvedPack.isFestive && festiveBackgroundEnabled,
          )
          FestiveAmbientOverlay(
            isFestiveTheme = resolvedPack.isFestive,
            snowColor = if (darkTheme) resolvedPack.snowColorDark else resolvedPack.snowColorLight,
            snowEnabled = snowfallEnabled,
            garlandEnabled = garlandEnabled,
            compactMode = compactEffects,
          )
        }
      } else {
        content()
      }
    }
  }
}
