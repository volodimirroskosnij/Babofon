package com.babofon.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.babofon.app.R
import kotlin.math.PI
import kotlin.math.sin

private data class SnowflakeSpec(
  val xFraction: Float,
  val ySeed: Float,
  val radiusDp: Float,
  val speedFractionPerSec: Float,
  val phase: Float,
  val driftDp: Float,
  val alpha: Float,
)

private val FULL_SNOWFLAKES = List(28) { i ->
  val s1 = ((i * 73 + 19) % 100) / 100f
  val s2 = ((i * 37 + 41) % 100) / 100f
  val s3 = ((i * 53 + 7) % 100) / 100f
  SnowflakeSpec(
    xFraction = s1,
    ySeed = s2,
    radiusDp = 1.6f + s3 * 2.2f,
    speedFractionPerSec = 0.045f + s3 * 0.055f,
    phase = s1 * (2f * PI.toFloat()),
    driftDp = 6f + s2 * 10f,
    alpha = 0.22f + s3 * 0.34f,
  )
}

private val COMPACT_SNOWFLAKES = FULL_SNOWFLAKES.take(15)

private val GARLAND_COLORS = listOf(
  Color(0xFFFF595E),
  Color(0xFFFFCA3A),
  Color(0xFF56CCF2),
  Color(0xFF8AC926),
)

@Composable
fun BabofonBrandLogo(
  modifier: Modifier = Modifier,
  size: Dp = 44.dp,
  contentDescription: String? = null,
) {
  val brand = LocalBabofonThemeBrand.current
  val resId = if (brand.useNewYearLogo) {
    R.drawable.ic_babofon_logo_new_year
  } else {
    R.drawable.ic_babofon_logo
  }
  Image(
    painter = painterResource(resId),
    contentDescription = contentDescription,
    contentScale = ContentScale.Fit,
    modifier = modifier.size(size),
  )
}

@Composable
fun FestiveBackgroundDecor(
  glowColor: Color,
  isDarkTheme: Boolean,
  enabled: Boolean,
  modifier: Modifier = Modifier,
) {
  if (!enabled || glowColor == Color.Transparent) return
  Canvas(modifier = modifier.fillMaxSize()) {
    if (size.width <= 0f || size.height <= 0f) return@Canvas
    val topAlpha = if (isDarkTheme) 0.16f else 0.13f
    val bottomAlpha = if (isDarkTheme) 0.10f else 0.09f
    drawRect(
      brush = Brush.radialGradient(
        colors = listOf(glowColor.copy(alpha = topAlpha), Color.Transparent),
        center = Offset(size.width * 0.18f, size.height * 0.08f),
        radius = size.width * 0.85f,
      ),
    )
    drawRect(
      brush = Brush.radialGradient(
        colors = listOf(Color(0xFFF4C55E).copy(alpha = bottomAlpha), Color.Transparent),
        center = Offset(size.width * 0.86f, size.height * 0.88f),
        radius = size.width * 0.72f,
      ),
    )
  }
}

/**
 * Lightweight, non-touch-blocking ambient holiday overlay (snowflakes and top bulb garland).
 * Automatically pauses the frame ticker when the lifecycle leaves ON_START.
 */
@Composable
fun FestiveAmbientOverlay(
  isFestiveTheme: Boolean,
  snowColor: Color,
  snowEnabled: Boolean,
  garlandEnabled: Boolean,
  modifier: Modifier = Modifier,
  compactMode: Boolean = false,
) {
  if (!isFestiveTheme || (!snowEnabled && !garlandEnabled)) return

  val lifecycleOwner = LocalLifecycleOwner.current
  var isStarted by remember {
    mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
  }
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_START -> isStarted = true
        Lifecycle.Event.ON_STOP -> isStarted = false
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  var elapsedSec by remember { mutableFloatStateOf(0f) }
  val needsAnimation = isStarted &&
    ((snowEnabled && snowColor != Color.Transparent) || (garlandEnabled && !compactMode))
  LaunchedEffect(needsAnimation) {
    if (!needsAnimation) return@LaunchedEffect
    var lastNanos = 0L
    while (true) {
      withFrameNanos { frameNanos ->
        if (lastNanos != 0L) {
          val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
          elapsedSec += dt
        }
        lastNanos = frameNanos
      }
    }
  }

  val flakes = if (compactMode) COMPACT_SNOWFLAKES else FULL_SNOWFLAKES
  val statusBarTopPx = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
  val garlandPath = remember { Path() }

  Box(modifier = modifier.fillMaxSize()) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val h = size.height
      val w = size.width
      if (w <= 0f || h <= 0f) return@Canvas
      if (snowEnabled && snowColor != Color.Transparent) {
        flakes.forEach { flake ->
          val progress = (flake.ySeed + elapsedSec * flake.speedFractionPerSec) % 1f
          val y = progress * h
          val swayPx = sin(elapsedSec * 1.4f + flake.phase) * flake.driftDp.dp.toPx()
          val x = ((flake.xFraction * w + swayPx) % w + w) % w
          drawCircle(
            color = snowColor.copy(alpha = flake.alpha),
            radius = flake.radiusDp.dp.toPx(),
            center = Offset(x, y),
          )
        }
      }

      if (garlandEnabled && !compactMode) {
        val bulbCount = 11
        val topY = (statusBarTopPx - 2.dp.toPx()).coerceAtLeast(0f)
        val sag = 10.dp.toPx()
        val span = size.width / bulbCount.toFloat()

        garlandPath.reset()
        garlandPath.moveTo(0f, topY)
        for (i in 0 until bulbCount) {
          val x0 = i * span
          val x1 = (i + 1) * span
          val cx = (x0 + x1) * 0.5f
          garlandPath.quadraticTo(cx, topY + sag, x1, topY)
        }
        drawPath(
          path = garlandPath,
          color = Color(0xFF4B5E54).copy(alpha = 0.55f),
          style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
        )

        val bulbRadius = 3.2.dp.toPx()
        val glowRadius = 8.5.dp.toPx()
        for (i in 0 until bulbCount) {
          val bx = (i + 0.5f) * span
          val by = topY + sag * 0.52f + bulbRadius * 0.7f
          val pulse = 0.45f + 0.55f * (0.5f + 0.5f * sin(elapsedSec * 2.2f + i * 0.85f))
          val bulbColor = GARLAND_COLORS[i % GARLAND_COLORS.size]
          drawCircle(
            color = bulbColor.copy(alpha = 0.22f * pulse),
            radius = glowRadius,
            center = Offset(bx, by),
          )
          drawCircle(
            color = bulbColor.copy(alpha = 0.65f + 0.35f * pulse),
            radius = bulbRadius,
            center = Offset(bx, by),
          )
        }
      }
    }
  }
}
