package com.babofon.app.feature.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.datastore.UserSettings
import com.babofon.app.core.model.ThemeMode
import com.babofon.app.ui.theme.BuiltinThemeIds

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomizationScreen(
  onBackClick: () -> Unit,
  viewModel: CustomizationViewModel = hiltViewModel(),
) {
  val settings by viewModel.userSettings.collectAsStateWithLifecycle()
  val remotePacks by viewModel.remotePacks.collectAsStateWithLifecycle()
  val isUkrainian by viewModel.isUkrainian.collectAsStateWithLifecycle()

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.customization_title)) },
        navigationIcon = {
          IconButton(onClick = onBackClick) {
            Icon(
              painter = painterResource(R.drawable.ic_arrow_back),
              contentDescription = stringResource(R.string.action_back),
            )
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        text = stringResource(R.string.customization_themes_section),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
      )

      ThemePackCard(
        title = stringResource(R.string.theme_pack_default_title),
        description = stringResource(R.string.theme_pack_default_desc),
        logoRes = R.drawable.ic_babofon_logo,
        selected = settings.themePackId == BuiltinThemeIds.DEFAULT,
        showThemeModeSelector = true,
        showFestiveEffects = false,
        settings = settings,
        onSelectPack = { viewModel.selectThemePack(BuiltinThemeIds.DEFAULT) },
        onSelectThemeMode = viewModel::setThemeMode,
        onFestiveBackgroundChange = viewModel::setFestiveBackground,
        onSnowfallChange = viewModel::setSnowfall,
        onGarlandChange = viewModel::setGarland,
      )

      ThemePackCard(
        title = stringResource(R.string.theme_pack_new_year_title),
        description = stringResource(R.string.theme_pack_new_year_desc),
        logoRes = R.drawable.ic_babofon_logo_new_year,
        selected = settings.themePackId == BuiltinThemeIds.NEW_YEAR,
        showThemeModeSelector = false,
        showFestiveEffects = true,
        settings = settings,
        onSelectPack = { viewModel.selectThemePack(BuiltinThemeIds.NEW_YEAR) },
        onSelectThemeMode = viewModel::setThemeMode,
        onFestiveBackgroundChange = viewModel::setFestiveBackground,
        onSnowfallChange = viewModel::setSnowfall,
        onGarlandChange = viewModel::setGarland,
      )

      remotePacks.forEach { pack ->
        ThemePackCard(
          title = if (isUkrainian) pack.titleUk else pack.titleEn,
          description = (if (isUkrainian) pack.descriptionUk else pack.descriptionEn)
            .ifBlank { stringResource(R.string.customization_remote_pack_default_desc) },
          logoRes = if (pack.usesNewYearLogo) R.drawable.ic_babofon_logo_new_year else R.drawable.ic_babofon_logo,
          selected = settings.themePackId == pack.id,
          showThemeModeSelector = true,
          showFestiveEffects = pack.isFestive,
          settings = settings,
          onSelectPack = { viewModel.selectThemePack(pack.id) },
          onSelectThemeMode = viewModel::setThemeMode,
          onFestiveBackgroundChange = viewModel::setFestiveBackground,
          onSnowfallChange = viewModel::setSnowfall,
          onGarlandChange = viewModel::setGarland,
        )
      }

      Spacer(Modifier.height(12.dp))
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ThemePackCard(
  title: String,
  description: String,
  @DrawableRes logoRes: Int,
  selected: Boolean,
  showThemeModeSelector: Boolean,
  showFestiveEffects: Boolean,
  settings: UserSettings,
  onSelectPack: () -> Unit,
  onSelectThemeMode: (ThemeMode) -> Unit,
  onFestiveBackgroundChange: (Boolean) -> Unit,
  onSnowfallChange: (Boolean) -> Unit,
  onGarlandChange: (Boolean) -> Unit,
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    colors = CardDefaults.cardColors(
      containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
      } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
      },
    ),
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp)),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clickable(onClick = onSelectPack)
          .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Image(
          painter = painterResource(logoRes),
          contentDescription = title,
          modifier = Modifier.size(48.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (selected) {
          Icon(
            painter = painterResource(R.drawable.ic_check_circle),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
          )
        }
      }

      AnimatedVisibility(
        visible = selected && (showThemeModeSelector || showFestiveEffects),
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Divider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

          if (showThemeModeSelector) {
            Text(
              text = stringResource(R.string.settings_theme_mode),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              FilterChip(
                selected = settings.themeMode == ThemeMode.SYSTEM,
                onClick = { onSelectThemeMode(ThemeMode.SYSTEM) },
                label = { Text(stringResource(R.string.theme_system)) },
              )
              FilterChip(
                selected = settings.themeMode == ThemeMode.LIGHT,
                onClick = { onSelectThemeMode(ThemeMode.LIGHT) },
                label = { Text(stringResource(R.string.theme_light)) },
              )
              FilterChip(
                selected = settings.themeMode == ThemeMode.DARK,
                onClick = { onSelectThemeMode(ThemeMode.DARK) },
                label = { Text(stringResource(R.string.theme_dark)) },
              )
            }
          }

          if (showFestiveEffects) {
            Text(
              text = stringResource(R.string.customization_effects_section),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.SemiBold,
            )
            EffectSwitchRow(
              title = stringResource(R.string.effect_bg_title),
              subtitle = stringResource(R.string.effect_bg_desc),
              checked = settings.festiveBackgroundEnabled,
              onCheckedChange = onFestiveBackgroundChange,
            )
            EffectSwitchRow(
              title = stringResource(R.string.effect_snow_title),
              subtitle = stringResource(R.string.effect_snow_desc),
              checked = settings.snowfallEnabled,
              onCheckedChange = onSnowfallChange,
            )
            EffectSwitchRow(
              title = stringResource(R.string.effect_garland_title),
              subtitle = stringResource(R.string.effect_garland_desc),
              checked = settings.garlandEnabled,
              onCheckedChange = onGarlandChange,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun EffectSwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .clickable { onCheckedChange(!checked) }
      .padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(text = title, style = MaterialTheme.typography.titleSmall)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}
