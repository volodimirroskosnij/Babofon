package com.babofon.app.ui.editor

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

enum class EditableScreenId(val id: String) {
  INCOMING_CALL("incoming_call"),
}

enum class IncomingCallButtonId {
  ANSWER,
  IGNORE,
  DECLINE,
}

enum class IncomingCallLayoutPreset {
  ANSWER_LEFT,
  DECLINE_LEFT,
  LARGE_ACCESSIBLE,
  VERTICAL_STACK,
}

data class CallButtonLayoutConfig(
  val xFraction: Float,
  val yFraction: Float,
  val sizeDp: Float,
  val colorArgb: Long,
  val visible: Boolean = true,
) {
  fun sanitized(alwaysVisible: Boolean = false): CallButtonLayoutConfig = copy(
    xFraction = xFraction.takeIf { it.isFinite() }?.coerceIn(MIN_FRACTION, MAX_FRACTION) ?: 0.5f,
    yFraction = yFraction.takeIf { it.isFinite() }?.coerceIn(MIN_FRACTION, MAX_FRACTION) ?: 0.85f,
    sizeDp = sizeDp.takeIf { it.isFinite() }?.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP) ?: DEFAULT_PRIMARY_SIZE_DP,
    colorArgb = (colorArgb and 0x00FFFFFFL) or 0xFF000000L,
    visible = if (alwaysVisible) true else visible,
  )

  companion object {
    const val MIN_FRACTION = 0.08f
    const val MAX_FRACTION = 0.92f
    const val MIN_SIZE_DP = 48f
    const val MAX_SIZE_DP = 104f
    const val DEFAULT_PRIMARY_SIZE_DP = 68f
    const val DEFAULT_SECONDARY_SIZE_DP = 60f
  }
}

data class IncomingCallLayoutConfig(
  val answer: CallButtonLayoutConfig = DefaultAnswer,
  val ignore: CallButtonLayoutConfig = DefaultIgnore,
  val decline: CallButtonLayoutConfig = DefaultDecline,
  val showLabels: Boolean = true,
) {
  fun button(id: IncomingCallButtonId): CallButtonLayoutConfig = when (id) {
    IncomingCallButtonId.ANSWER -> answer
    IncomingCallButtonId.IGNORE -> ignore
    IncomingCallButtonId.DECLINE -> decline
  }

  fun updateButton(
    id: IncomingCallButtonId,
    transform: (CallButtonLayoutConfig) -> CallButtonLayoutConfig,
  ): IncomingCallLayoutConfig = when (id) {
    IncomingCallButtonId.ANSWER -> copy(answer = transform(answer).sanitized(alwaysVisible = true))
    IncomingCallButtonId.IGNORE -> copy(ignore = transform(ignore).sanitized(alwaysVisible = false))
    IncomingCallButtonId.DECLINE -> copy(decline = transform(decline).sanitized(alwaysVisible = true))
  }

  fun isAnswerLeftOfDecline(): Boolean = answer.xFraction <= decline.xFraction

  fun sanitized(): IncomingCallLayoutConfig = copy(
    answer = answer.sanitized(alwaysVisible = true),
    ignore = ignore.sanitized(alwaysVisible = false),
    decline = decline.sanitized(alwaysVisible = true),
  )

  companion object {
    const val COLOR_ANSWER_GREEN = 0xFF22A047L
    const val COLOR_IGNORE_GRAY = 0xFF474E59L
    const val COLOR_DECLINE_RED = 0xFFD93025L

    val DefaultAnswer = CallButtonLayoutConfig(
      xFraction = 0.81f,
      yFraction = 0.85f,
      sizeDp = CallButtonLayoutConfig.DEFAULT_PRIMARY_SIZE_DP,
      colorArgb = COLOR_ANSWER_GREEN,
      visible = true,
    )
    val DefaultIgnore = CallButtonLayoutConfig(
      xFraction = 0.50f,
      yFraction = 0.85f,
      sizeDp = CallButtonLayoutConfig.DEFAULT_SECONDARY_SIZE_DP,
      colorArgb = COLOR_IGNORE_GRAY,
      visible = true,
    )
    val DefaultDecline = CallButtonLayoutConfig(
      xFraction = 0.19f,
      yFraction = 0.85f,
      sizeDp = CallButtonLayoutConfig.DEFAULT_PRIMARY_SIZE_DP,
      colorArgb = COLOR_DECLINE_RED,
      visible = true,
    )

    val Default = IncomingCallLayoutConfig()

    fun fromPreset(preset: IncomingCallLayoutPreset): IncomingCallLayoutConfig = when (preset) {
      IncomingCallLayoutPreset.DECLINE_LEFT -> Default
      IncomingCallLayoutPreset.ANSWER_LEFT -> Default.copy(
        answer = DefaultAnswer.copy(xFraction = 0.19f),
        decline = DefaultDecline.copy(xFraction = 0.81f),
      )
      IncomingCallLayoutPreset.LARGE_ACCESSIBLE -> IncomingCallLayoutConfig(
        decline = DefaultDecline.copy(xFraction = 0.24f, yFraction = 0.85f, sizeDp = 86f),
        ignore = DefaultIgnore.copy(xFraction = 0.50f, yFraction = 0.67f, sizeDp = 64f),
        answer = DefaultAnswer.copy(xFraction = 0.76f, yFraction = 0.85f, sizeDp = 86f),
        showLabels = true,
      )
      IncomingCallLayoutPreset.VERTICAL_STACK -> IncomingCallLayoutConfig(
        answer = DefaultAnswer.copy(xFraction = 0.50f, yFraction = 0.63f, sizeDp = 70f),
        ignore = DefaultIgnore.copy(xFraction = 0.50f, yFraction = 0.76f, sizeDp = 58f),
        decline = DefaultDecline.copy(xFraction = 0.50f, yFraction = 0.89f, sizeDp = 70f),
        showLabels = true,
      )
    }
  }
}

data class ScreenLayoutsConfig(
  val version: Int = CURRENT_VERSION,
  val incomingCall: IncomingCallLayoutConfig = IncomingCallLayoutConfig.Default,
) {
  fun sanitized(): ScreenLayoutsConfig = copy(
    version = CURRENT_VERSION,
    incomingCall = incomingCall.sanitized(),
  )

  companion object {
    const val CURRENT_VERSION = 1
    val Default = ScreenLayoutsConfig()
  }
}

data class SnapPositionResult(
  val xFraction: Float,
  val yFraction: Float,
  val guideX: Float?,
  val guideY: Float?,
)

object InterfaceLayoutMath {
  const val SNAP_THRESHOLD = 0.025f

  val SWATCH_COLORS: List<Long> = listOf(
    IncomingCallLayoutConfig.COLOR_ANSWER_GREEN,
    0xFF15803DL,
    0xFF10B981L,
    IncomingCallLayoutConfig.COLOR_DECLINE_RED,
    0xFFE11D48L,
    0xFFEA580CL,
    0xFFD97706L,
    0xFFEAB308L,
    0xFF2563EBL,
    0xFF0284C7L,
    0xFF7C3AEDL,
    0xFFC026D3L,
    IncomingCallLayoutConfig.COLOR_IGNORE_GRAY,
    0xFF1F2937L,
    0xFFF3F4F6L,
  )

  fun snapPosition(
    rawX: Float,
    rawY: Float,
    siblingPoints: List<Pair<Float, Float>>,
    enableSnap: Boolean = true,
  ): SnapPositionResult {
    val clampedX = rawX.takeIf { it.isFinite() }
      ?.coerceIn(CallButtonLayoutConfig.MIN_FRACTION, CallButtonLayoutConfig.MAX_FRACTION) ?: 0.5f
    val clampedY = rawY.takeIf { it.isFinite() }
      ?.coerceIn(CallButtonLayoutConfig.MIN_FRACTION, CallButtonLayoutConfig.MAX_FRACTION) ?: 0.85f
    if (!enableSnap) {
      return SnapPositionResult(clampedX, clampedY, null, null)
    }

    val xTargets = buildList {
      add(0.50f)
      siblingPoints.forEach { add(it.first) }
    }
    val yTargets = buildList {
      add(0.85f)
      siblingPoints.forEach { add(it.second) }
    }

    var snappedX = clampedX
    var guideX: Float? = null
    var bestDx = SNAP_THRESHOLD
    for (target in xTargets) {
      val d = abs(clampedX - target)
      if (d <= bestDx) {
        bestDx = d
        snappedX = target
        guideX = target
      }
    }

    var snappedY = clampedY
    var guideY: Float? = null
    var bestDy = SNAP_THRESHOLD
    for (target in yTargets) {
      val d = abs(clampedY - target)
      if (d <= bestDy) {
        bestDy = d
        snappedY = target
        guideY = target
      }
    }

    return SnapPositionResult(
      xFraction = snappedX.coerceIn(CallButtonLayoutConfig.MIN_FRACTION, CallButtonLayoutConfig.MAX_FRACTION),
      yFraction = snappedY.coerceIn(CallButtonLayoutConfig.MIN_FRACTION, CallButtonLayoutConfig.MAX_FRACTION),
      guideX = guideX,
      guideY = guideY,
    )
  }

  fun contrastingIconArgb(backgroundArgb: Long): Long {
    val r = ((backgroundArgb shr 16) and 0xFFL).toDouble() / 255.0
    val g = ((backgroundArgb shr 8) and 0xFFL).toDouble() / 255.0
    val b = (backgroundArgb and 0xFFL).toDouble() / 255.0
    val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
    return if (luma > 0.62) 0xFF111318L else 0xFFFFFFFFL
  }

  fun hsvToOpaqueArgb(hue: Float, saturation: Float, value: Float): Long {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (r1, g1, b1) = when {
      h < 60f -> Triple(c, x, 0f)
      h < 120f -> Triple(x, c, 0f)
      h < 180f -> Triple(0f, c, x)
      h < 240f -> Triple(0f, x, c)
      h < 300f -> Triple(x, 0f, c)
      else -> Triple(c, 0f, x)
    }
    val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255).toLong()
    val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255).toLong()
    val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255).toLong()
    return 0xFF000000L or (r shl 16) or (g shl 8) or b
  }

  fun argbToHsv(argb: Long): Triple<Float, Float, Float> {
    val r = ((argb shr 16) and 0xFFL).toFloat() / 255f
    val g = ((argb shr 8) and 0xFFL).toFloat() / 255f
    val b = (argb and 0xFFL).toFloat() / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val hue = when {
      delta < 1e-5f -> 0f
      max == r -> 60f * (((g - b) / delta) % 6f)
      max == g -> 60f * (((b - r) / delta) + 2f)
      else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val sat = if (max < 1e-5f) 0f else delta / max
    return Triple(hue, sat, max)
  }
}

object InterfaceLayoutCodec {
  private const val MAX_JSON_CHARS = 16_384

  fun encode(config: ScreenLayoutsConfig): String {
    val clean = config.sanitized()
    val root = JSONObject().apply {
      put("version", clean.version)
      put("incomingCall", encodeIncomingCallObject(clean.incomingCall))
    }
    return root.toString()
  }

  fun decodeOrNull(raw: String?): ScreenLayoutsConfig? {
    if (raw.isNullOrBlank() || raw.length > MAX_JSON_CHARS) {
      return null
    }
    return runCatching {
      val root = JSONObject(raw)
      val incomingObj = root.optJSONObject("incomingCall") ?: return@runCatching null
      ScreenLayoutsConfig(
        version = ScreenLayoutsConfig.CURRENT_VERSION,
        incomingCall = decodeIncomingCallObject(incomingObj),
      )
    }.getOrNull()
  }

  fun decode(raw: String?): ScreenLayoutsConfig =
    decodeOrNull(raw) ?: ScreenLayoutsConfig.Default

  fun encodeIncomingCall(config: IncomingCallLayoutConfig): String =
    encodeIncomingCallObject(config.sanitized()).toString()

  fun decodeIncomingCall(raw: String?): IncomingCallLayoutConfig {
    if (raw.isNullOrBlank() || raw.length > MAX_JSON_CHARS) {
      return IncomingCallLayoutConfig.Default
    }
    return runCatching {
      decodeIncomingCallObject(JSONObject(raw))
    }.getOrDefault(IncomingCallLayoutConfig.Default)
  }

  private fun encodeIncomingCallObject(config: IncomingCallLayoutConfig): JSONObject = JSONObject().apply {
    put("showLabels", config.showLabels)
    put("answer", encodeButton(config.answer))
    put("ignore", encodeButton(config.ignore))
    put("decline", encodeButton(config.decline))
  }

  private fun decodeIncomingCallObject(incomingObj: JSONObject): IncomingCallLayoutConfig =
    IncomingCallLayoutConfig(
      answer = decodeButton(incomingObj.optJSONObject("answer"), IncomingCallLayoutConfig.DefaultAnswer, alwaysVisible = true),
      ignore = decodeButton(incomingObj.optJSONObject("ignore"), IncomingCallLayoutConfig.DefaultIgnore, alwaysVisible = false),
      decline = decodeButton(incomingObj.optJSONObject("decline"), IncomingCallLayoutConfig.DefaultDecline, alwaysVisible = true),
      showLabels = incomingObj.optBoolean("showLabels", true),
    ).sanitized()

  private fun encodeButton(btn: CallButtonLayoutConfig): JSONObject = JSONObject().apply {
    put("x", btn.xFraction.toDouble())
    put("y", btn.yFraction.toDouble())
    put("sizeDp", btn.sizeDp.toDouble())
    put("colorArgb", btn.colorArgb)
    put("visible", btn.visible)
  }

  private fun decodeButton(
    obj: JSONObject?,
    fallback: CallButtonLayoutConfig,
    alwaysVisible: Boolean,
  ): CallButtonLayoutConfig {
    if (obj == null) return fallback.sanitized(alwaysVisible = alwaysVisible)
    val x = obj.optDouble("x", fallback.xFraction.toDouble()).toFloat()
    val y = obj.optDouble("y", fallback.yFraction.toDouble()).toFloat()
    val sizeDp = obj.optDouble("sizeDp", fallback.sizeDp.toDouble()).toFloat()
    val color = if (!obj.isNull("colorArgb")) obj.optLong("colorArgb", fallback.colorArgb) else fallback.colorArgb
    val visible = if (alwaysVisible) true else obj.optBoolean("visible", fallback.visible)
    return CallButtonLayoutConfig(
      xFraction = x,
      yFraction = y,
      sizeDp = sizeDp,
      colorArgb = color,
      visible = visible,
    ).sanitized(alwaysVisible = alwaysVisible)
  }
}
