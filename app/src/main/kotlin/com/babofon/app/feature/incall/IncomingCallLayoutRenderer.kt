package com.babofon.app.feature.incall

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.babofon.app.R
import com.babofon.app.ui.editor.CallButtonLayoutConfig
import com.babofon.app.ui.editor.IncomingCallButtonId
import com.babofon.app.ui.editor.IncomingCallLayoutConfig
import com.babofon.app.ui.editor.InterfaceLayoutMath
import kotlin.math.roundToInt

object CallActionColors {
  val HangupRed = Color(IncomingCallLayoutConfig.COLOR_DECLINE_RED)
  val HangupContentWhite = Color.White
}

@Composable
fun IncomingCallButtonsOverlay(
  layout: IncomingCallLayoutConfig,
  modifier: Modifier = Modifier,
  editable: Boolean = false,
  selectedButton: IncomingCallButtonId? = null,
  guideX: Float? = null,
  guideY: Float? = null,
  onAnswer: () -> Unit = {},
  onIgnore: () -> Unit = {},
  onDecline: () -> Unit = {},
  onSelectButton: (IncomingCallButtonId) -> Unit = {},
  onDragStart: (IncomingCallButtonId) -> Unit = {},
  onDragPosition: (IncomingCallButtonId, Float, Float) -> Unit = { _, _, _ -> },
  onDragEnd: () -> Unit = {},
) {
  val density = LocalDensity.current

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
    val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

    if (editable && (guideX != null || guideY != null)) {
      val guideColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
      Canvas(modifier = Modifier.fillMaxSize()) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
        if (guideX != null) {
          val xPx = (guideX * size.width).coerceIn(0f, size.width)
          drawLine(
            color = guideColor,
            start = Offset(xPx, 0f),
            end = Offset(xPx, size.height),
            strokeWidth = 2.5f,
            pathEffect = dash,
          )
        }
        if (guideY != null) {
          val yPx = (guideY * size.height).coerceIn(0f, size.height)
          drawLine(
            color = guideColor,
            start = Offset(0f, yPx),
            end = Offset(size.width, yPx),
            strokeWidth = 2.5f,
            pathEffect = dash,
          )
        }
      }
    }

    val entries = listOf(
      Triple(IncomingCallButtonId.ANSWER, layout.answer, R.drawable.ic_call),
      Triple(IncomingCallButtonId.IGNORE, layout.ignore, R.drawable.ic_notifications_off),
      Triple(IncomingCallButtonId.DECLINE, layout.decline, R.drawable.ic_call_end),
    )

    entries.forEach { (id, config, iconRes) ->
      if (!config.visible) return@forEach

      val label = when (id) {
        IncomingCallButtonId.ANSWER -> stringResource(R.string.call_action_answer)
        IncomingCallButtonId.IGNORE -> stringResource(R.string.call_action_ignore)
        IncomingCallButtonId.DECLINE -> stringResource(R.string.call_action_decline)
      }
      val buttonDp = config.sizeDp.dp
      val iconDp = (config.sizeDp * 0.42f).coerceIn(20f, 44f).dp
      val slotWidthDp = if (layout.showLabels) maxOf(config.sizeDp + 16f, 92f).dp else (config.sizeDp + 12f).dp
      val labelExtraHeightDp = if (layout.showLabels) 28.dp else 0.dp
      val slotHeightDp = buttonDp + 8.dp + labelExtraHeightDp

      val slotWPx = with(density) { slotWidthDp.toPx() }
      val slotHPx = with(density) { slotHeightDp.toPx() }
      val circleCenterOffsetYPx = with(density) { (4.dp + buttonDp / 2f).toPx() }
      val edgePadPx = with(density) { 6.dp.toPx() }

      val maxLeft = (containerW - slotWPx - edgePadPx).coerceAtLeast(edgePadPx)
      val maxTop = (containerH - slotHPx - edgePadPx).coerceAtLeast(edgePadPx)
      val leftPx = (config.xFraction * containerW - slotWPx / 2f).coerceIn(edgePadPx, maxLeft)
      val topPx = (config.yFraction * containerH - circleCenterOffsetYPx).coerceIn(edgePadPx, maxTop)

      val bgColor = Color(config.colorArgb)
      val contentColor = Color(InterfaceLayoutMath.contrastingIconArgb(config.colorArgb))
      val isSelected = editable && selectedButton == id

      val currentConfig by rememberUpdatedState(config)
      val currentOnSelect by rememberUpdatedState(onSelectButton)
      val currentOnDragStart by rememberUpdatedState(onDragStart)
      val currentOnDragPosition by rememberUpdatedState(onDragPosition)
      val currentOnDragEnd by rememberUpdatedState(onDragEnd)
      var rawX by remember(id) { mutableFloatStateOf(config.xFraction) }
      var rawY by remember(id) { mutableFloatStateOf(config.yFraction) }

      val actionClick: () -> Unit = when (id) {
        IncomingCallButtonId.ANSWER -> onAnswer
        IncomingCallButtonId.IGNORE -> onIgnore
        IncomingCallButtonId.DECLINE -> onDecline
      }

      val interactionModifier = if (editable) {
        Modifier
          .clickable { currentOnSelect(id) }
          .pointerInput(id, containerW, containerH) {
            detectDragGestures(
              onDragStart = {
                rawX = currentConfig.xFraction
                rawY = currentConfig.yFraction
                currentOnDragStart(id)
              },
              onDragEnd = { currentOnDragEnd() },
              onDragCancel = { currentOnDragEnd() },
              onDrag = { change, dragAmount ->
                change.consume()
                rawX = (rawX + dragAmount.x / containerW)
                  .coerceIn(CallButtonLayoutConfig.MIN_FRACTION, CallButtonLayoutConfig.MAX_FRACTION)
                rawY = (rawY + dragAmount.y / containerH)
                  .coerceIn(CallButtonLayoutConfig.MIN_FRACTION, CallButtonLayoutConfig.MAX_FRACTION)
                currentOnDragPosition(id, rawX, rawY)
              },
            )
          }
      } else {
        Modifier.clickable(onClick = actionClick)
      }

      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
          .absoluteOffset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
          .widthIn(min = slotWidthDp, max = slotWidthDp)
          .clip(RoundedCornerShape(20.dp))
          .then(interactionModifier)
          .padding(horizontal = 4.dp, vertical = 4.dp),
      ) {
        Surface(
          shape = CircleShape,
          color = bgColor,
          contentColor = contentColor,
          shadowElevation = if (isSelected) 10.dp else 4.dp,
          border = if (isSelected) BorderStroke(3.dp, Color.White) else null,
          modifier = Modifier.size(buttonDp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              painter = painterResource(iconRes),
              contentDescription = label,
              modifier = Modifier.size(iconDp),
            )
          }
        }
        if (layout.showLabels) {
          Spacer(Modifier.height(6.dp))
          Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}
