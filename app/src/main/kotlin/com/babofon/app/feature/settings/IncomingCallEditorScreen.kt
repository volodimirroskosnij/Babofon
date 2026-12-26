package com.babofon.app.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.common.findActivity
import com.babofon.app.core.designsystem.ContactAvatar
import com.babofon.app.core.designsystem.SimBadge
import com.babofon.app.core.model.ThemeMode
import com.babofon.app.feature.incall.IncomingCallButtonsOverlay
import com.babofon.app.ui.editor.CallButtonLayoutConfig
import com.babofon.app.ui.editor.IncomingCallButtonId
import com.babofon.app.ui.editor.IncomingCallLayoutConfig
import com.babofon.app.ui.editor.IncomingCallLayoutPreset
import com.babofon.app.ui.editor.InterfaceLayoutCodec
import com.babofon.app.ui.editor.InterfaceLayoutMath
import com.babofon.app.ui.editor.ScreenLayoutsConfig
import com.babofon.app.ui.theme.BabofonBrandLogo
import com.babofon.app.ui.theme.BabofonTheme
import kotlin.math.roundToInt

@Composable
fun IncomingCallEditorScreen(
  onBackClick: () -> Unit,
  viewModel: InterfaceEditorViewModel = hiltViewModel(),
) {
  val settings by viewModel.userSettings.collectAsStateWithLifecycle()
  val savedIncomingLayout by viewModel.incomingCallLayout.collectAsStateWithLifecycle()
  val remotePacks by viewModel.remotePacks.collectAsStateWithLifecycle()
  val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()

  var savedDraftJson by rememberSaveable { mutableStateOf<String?>(null) }
  var draft by remember {
    mutableStateOf(
      savedDraftJson?.let { InterfaceLayoutCodec.decode(it).incomingCall }
        ?: savedIncomingLayout,
    )
  }
  val updateDraft: (IncomingCallLayoutConfig) -> Unit = { next ->
    val clean = next.sanitized()
    draft = clean
    savedDraftJson = InterfaceLayoutCodec.encode(ScreenLayoutsConfig(incomingCall = clean))
  }
  var selectedButtonName by rememberSaveable { mutableStateOf(IncomingCallButtonId.ANSWER.name) }
  val selectedButton = runCatching { IncomingCallButtonId.valueOf(selectedButtonName) }
    .getOrDefault(IncomingCallButtonId.ANSWER)
  val setSelectedButton: (IncomingCallButtonId) -> Unit = { selectedButtonName = it.name }
  var showInspector by rememberSaveable { mutableStateOf(false) }
  var showPresets by rememberSaveable { mutableStateOf(false) }
  var showCustomColor by rememberSaveable { mutableStateOf(false) }
  var isDragging by remember { mutableStateOf(false) }
  var guideX by remember { mutableStateOf<Float?>(null) }
  var guideY by remember { mutableStateOf<Float?>(null) }

  LaunchedEffect(savedIncomingLayout) {
    if (savedDraftJson == null) {
      draft = savedIncomingLayout
    }
  }

  LaunchedEffect(viewModel) {
    viewModel.saveCompletedEvents.collect {
      onBackClick()
    }
  }

  val activeBtn = draft.button(selectedButton)
  val placeInspectorAtTop = activeBtn.yFraction > 0.48f

  val view = LocalView.current
  if (!view.isInEditMode) {
    DisposableEffect(view) {
      val window = view.context.findActivity()?.window
      val controller = window?.let { WindowCompat.getInsetsController(it, view) }
      val prevLightStatus = controller?.isAppearanceLightStatusBars
      val prevLightNav = controller?.isAppearanceLightNavigationBars
      controller?.isAppearanceLightStatusBars = false
      controller?.isAppearanceLightNavigationBars = false
      onDispose {
        if (controller != null && prevLightStatus != null && prevLightNav != null) {
          controller.isAppearanceLightStatusBars = prevLightStatus
          controller.isAppearanceLightNavigationBars = prevLightNav
        }
      }
    }
  }

  BabofonTheme(
    themeMode = ThemeMode.DARK,
    themePackId = settings.themePackId,
    remotePacks = remotePacks,
    festiveBackgroundEnabled = settings.festiveBackgroundEnabled,
    snowfallEnabled = settings.snowfallEnabled,
    garlandEnabled = false,
    compactEffects = true,
    manageSystemBars = false,
    renderAmbientEffects = false,
  ) {
    Surface(
      modifier = Modifier.fillMaxSize(),
      color = MaterialTheme.colorScheme.background,
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .systemBarsPadding(),
      ) {
        // 1:1 incoming call live preview background (matches InCallActivity caller header)
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 112.dp, start = 24.dp, end = 24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          ContactAvatar(
            displayName = stringResource(R.string.interface_editor_sample_caller),
            photoUri = null,
            size = 104.dp,
          )
          Text(
            text = stringResource(R.string.interface_editor_sample_caller),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "+380 67 123 45 67",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            BabofonBrandLogo(size = 18.dp)
            Text(
              text = stringResource(R.string.call_status_incoming),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.primary,
            )
            SimBadge(simSlot = 1)
          }
          Spacer(Modifier.height(6.dp))
          Text(
            text = stringResource(R.string.interface_editor_drag_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
          )
        }

        // Full-screen interactive draggable button canvas (1:1 coordinates)
        IncomingCallButtonsOverlay(
          layout = draft,
          editable = true,
          selectedButton = selectedButton,
          guideX = guideX,
          guideY = guideY,
          onSelectButton = { id ->
            setSelectedButton(id)
            showPresets = false
            showInspector = true
          },
          onDragStart = { id ->
            setSelectedButton(id)
            isDragging = true
            showPresets = false
          },
          onDragPosition = { id, rawX, rawY ->
            val siblings = buildList {
              IncomingCallButtonId.values().forEach { other ->
                if (other != id) {
                  val b = draft.button(other)
                  if (b.visible) add(b.xFraction to b.yFraction)
                }
              }
            }
            val snapped = InterfaceLayoutMath.snapPosition(rawX, rawY, siblings, enableSnap = true)
            guideX = snapped.guideX
            guideY = snapped.guideY
            updateDraft(
              draft.updateButton(id) {
                it.copy(xFraction = snapped.xFraction, yFraction = snapped.yFraction)
              },
            )
          },
          onDragEnd = {
            isDragging = false
            guideX = null
            guideY = null
          },
        )

        // Compact top toolbar (fades out while actively dragging so even top edge is unobstructed)
        if (!isDragging) {
          Column(
            modifier = Modifier
              .align(Alignment.TopCenter)
              .fillMaxWidth()
              .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
              tonalElevation = 4.dp,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                IconButton(onClick = onBackClick) {
                  Icon(
                    painter = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.action_back),
                  )
                }
                Text(
                  text = stringResource(R.string.interface_editor_incoming_call_title),
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                TextButton(
                  onClick = {
                    updateDraft(IncomingCallLayoutConfig.Default)
                    showCustomColor = false
                  },
                  contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                  Text(stringResource(R.string.contact_photo_crop_reset), maxLines = 1)
                }
                Button(
                  onClick = { viewModel.saveIncomingCallLayout(draft) },
                  enabled = !isSaving,
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                  modifier = Modifier.height(36.dp),
                ) {
                  Text(stringResource(R.string.contact_save), maxLines = 1)
                }
              }
            }

            // Quick bar: button selector + Presets + Customize toggle
            LazyRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              contentPadding = PaddingValues(horizontal = 2.dp),
            ) {
              item {
                FilterChip(
                  selected = showInspector,
                  onClick = {
                    showPresets = false
                    showInspector = !showInspector
                  },
                  label = { Text(stringResource(R.string.interface_editor_style_btn), maxLines = 1) },
                )
              }
              item {
                FilterChip(
                  selected = showPresets,
                  onClick = {
                    showInspector = false
                    showPresets = !showPresets
                  },
                  label = { Text(stringResource(R.string.interface_editor_presets_btn), maxLines = 1) },
                )
              }
              items(IncomingCallButtonId.values().toList()) { id ->
                val labelRes = when (id) {
                  IncomingCallButtonId.ANSWER -> R.string.call_action_answer
                  IncomingCallButtonId.IGNORE -> R.string.call_action_ignore
                  IncomingCallButtonId.DECLINE -> R.string.call_action_decline
                }
                val btnCfg = draft.button(id)
                FilterChip(
                  selected = selectedButton == id,
                  onClick = {
                    setSelectedButton(id)
                    showPresets = false
                    showInspector = true
                  },
                  leadingIcon = {
                    Box(
                      modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(
                          if (btnCfg.visible) Color(btnCfg.colorArgb)
                          else MaterialTheme.colorScheme.outline,
                        ),
                    )
                  },
                  label = { Text(stringResource(labelRes), maxLines = 1) },
                )
              }
            }

            if (showPresets) {
              PresetsPanel(
                onSelectPreset = { preset ->
                  updateDraft(IncomingCallLayoutConfig.fromPreset(preset))
                  showPresets = false
                },
                onClose = { showPresets = false },
              )
            }

            if (showInspector && placeInspectorAtTop) {
              ButtonInspectorCard(
                selectedButton = selectedButton,
                layout = draft,
                showCustomColor = showCustomColor,
                onToggleCustomColor = { showCustomColor = !showCustomColor },
                onUpdateLayout = updateDraft,
                onClose = { showInspector = false },
              )
            }
          }

          if (showInspector && !placeInspectorAtTop) {
            Box(
              modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
              ButtonInspectorCard(
                selectedButton = selectedButton,
                layout = draft,
                showCustomColor = showCustomColor,
                onToggleCustomColor = { showCustomColor = !showCustomColor },
                onUpdateLayout = updateDraft,
                onClose = { showInspector = false },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PresetsPanel(
  onSelectPreset: (IncomingCallLayoutPreset) -> Unit,
  onClose: () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(18.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
    ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.interface_editor_presets_title),
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
        )
        IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
          Icon(
            painter = painterResource(R.drawable.ic_close),
            contentDescription = stringResource(R.string.contact_cancel),
            modifier = Modifier.size(18.dp),
          )
        }
      }
      val presets = listOf(
        IncomingCallLayoutPreset.ANSWER_LEFT to R.string.interface_editor_preset_answer_left,
        IncomingCallLayoutPreset.DECLINE_LEFT to R.string.interface_editor_preset_decline_left,
        IncomingCallLayoutPreset.LARGE_ACCESSIBLE to R.string.interface_editor_preset_large,
        IncomingCallLayoutPreset.VERTICAL_STACK to R.string.interface_editor_preset_vertical,
      )
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(presets) { (preset, labelRes) ->
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier
              .clip(RoundedCornerShape(12.dp))
              .clickable { onSelectPreset(preset) },
          ) {
            Text(
              text = stringResource(labelRes),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ButtonInspectorCard(
  selectedButton: IncomingCallButtonId,
  layout: IncomingCallLayoutConfig,
  showCustomColor: Boolean,
  onToggleCustomColor: () -> Unit,
  onUpdateLayout: (IncomingCallLayoutConfig) -> Unit,
  onClose: () -> Unit,
) {
  val btn = layout.button(selectedButton)
  val selectedTitle = when (selectedButton) {
    IncomingCallButtonId.ANSWER -> stringResource(R.string.call_action_answer)
    IncomingCallButtonId.IGNORE -> stringResource(R.string.call_action_ignore)
    IncomingCallButtonId.DECLINE -> stringResource(R.string.call_action_decline)
  }

  Card(
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
    ),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(max = 360.dp),
  ) {
    Column(
      modifier = Modifier
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.interface_editor_selected_btn, selectedTitle),
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
        )
        IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
          Icon(
            painter = painterResource(R.drawable.ic_close),
            contentDescription = stringResource(R.string.contact_cancel),
            modifier = Modifier.size(18.dp),
          )
        }
      }

      // Size slider
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.interface_editor_size_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = "${btn.sizeDp.roundToInt()} dp",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
          )
        }
        Slider(
          value = btn.sizeDp,
          onValueChange = { newSize ->
            onUpdateLayout(layout.updateButton(selectedButton) { it.copy(sizeDp = newSize) })
          },
          valueRange = CallButtonLayoutConfig.MIN_SIZE_DP..CallButtonLayoutConfig.MAX_SIZE_DP,
          modifier = Modifier.height(30.dp),
        )
      }

      // Color swatches + custom color toggle
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.interface_editor_color_label),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
          onClick = onToggleCustomColor,
          contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
          modifier = Modifier.height(26.dp),
        ) {
          Text(
            text = stringResource(
              if (showCustomColor) R.string.interface_editor_hide_custom_color
              else R.string.interface_editor_custom_color,
            ),
            style = MaterialTheme.typography.labelMedium,
          )
        }
      }

      LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        items(InterfaceLayoutMath.SWATCH_COLORS) { swatchArgb ->
          val picked = btn.colorArgb == swatchArgb
          val checkTint = Color(InterfaceLayoutMath.contrastingIconArgb(swatchArgb))
          Surface(
            shape = CircleShape,
            color = Color(swatchArgb),
            border = if (picked) BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
            modifier = Modifier
              .size(34.dp)
              .clip(CircleShape)
              .clickable {
                onUpdateLayout(layout.updateButton(selectedButton) { it.copy(colorArgb = swatchArgb) })
              },
          ) {
            if (picked) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  painter = painterResource(R.drawable.ic_check),
                  contentDescription = null,
                  tint = checkTint,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }

      if (showCustomColor) {
        val (curHue, curSat, curVal) = remember(btn.colorArgb) {
          InterfaceLayoutMath.argbToHsv(btn.colorArgb)
        }
        val activeSat = if (curSat < 0.12f) 0.85f else curSat
        val activeVal = curVal.coerceIn(0.25f, 1f)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(6.dp)
              .clip(RoundedCornerShape(3.dp))
              .background(
                Brush.horizontalGradient(
                  listOf(
                    Color(0xFFFF0000),
                    Color(0xFFFFFF00),
                    Color(0xFF00FF00),
                    Color(0xFF00FFFF),
                    Color(0xFF0000FF),
                    Color(0xFFFF00FF),
                    Color(0xFFFF0000),
                  ),
                ),
              ),
          )
          Slider(
            value = curHue,
            onValueChange = { hue ->
              val next = InterfaceLayoutMath.hsvToOpaqueArgb(hue, activeSat, activeVal)
              onUpdateLayout(layout.updateButton(selectedButton) { it.copy(colorArgb = next) })
            },
            valueRange = 0f..360f,
            modifier = Modifier.height(28.dp),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = stringResource(R.string.interface_editor_brightness_label),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
              value = curVal,
              onValueChange = { brightness ->
                val next = InterfaceLayoutMath.hsvToOpaqueArgb(curHue, curSat, brightness)
                onUpdateLayout(layout.updateButton(selectedButton) { it.copy(colorArgb = next) })
              },
              valueRange = 0.15f..1f,
              modifier = Modifier
                .weight(1f)
                .height(28.dp),
            )
          }
        }
      }

      // Show labels toggle + optional Hide Ignore toggle
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.interface_editor_show_labels),
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.weight(1f),
        )
        Switch(
          checked = layout.showLabels,
          onCheckedChange = { checked -> onUpdateLayout(layout.copy(showLabels = checked)) },
        )
      }

      if (selectedButton == IncomingCallButtonId.IGNORE) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.interface_editor_show_ignore_btn),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
          )
          Switch(
            checked = layout.ignore.visible,
            onCheckedChange = { visible ->
              onUpdateLayout(layout.updateButton(IncomingCallButtonId.IGNORE) { it.copy(visible = visible) })
            },
          )
        }
      }
    }
  }
}
