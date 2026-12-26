package com.babofon.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InterfaceLayoutModelsTest {

  @Test
  fun defaultIncomingLayout_hasRedDeclineLeftAndGreenAnswerRight() {
    val def = IncomingCallLayoutConfig.Default
    assertFalse(def.isAnswerLeftOfDecline())
    assertEquals(IncomingCallLayoutConfig.COLOR_ANSWER_GREEN, def.answer.colorArgb)
    assertEquals(IncomingCallLayoutConfig.COLOR_IGNORE_GRAY, def.ignore.colorArgb)
    assertEquals(IncomingCallLayoutConfig.COLOR_DECLINE_RED, def.decline.colorArgb)
    assertTrue(def.answer.visible)
    assertTrue(def.ignore.visible)
    assertTrue(def.decline.visible)
    assertTrue(def.showLabels)
    assertEquals("incoming_call", EditableScreenId.INCOMING_CALL.id)
  }

  @Test
  fun allPresets_satisfyLayoutAndVisibilityInvariants() {
    val declineLeft = IncomingCallLayoutConfig.fromPreset(IncomingCallLayoutPreset.DECLINE_LEFT)
    assertEquals(IncomingCallLayoutConfig.Default, declineLeft)
    assertFalse(declineLeft.isAnswerLeftOfDecline())

    val answerLeft = IncomingCallLayoutConfig.fromPreset(IncomingCallLayoutPreset.ANSWER_LEFT)
    assertTrue(answerLeft.isAnswerLeftOfDecline())
    assertTrue(answerLeft.answer.xFraction < answerLeft.ignore.xFraction)
    assertTrue(answerLeft.ignore.xFraction < answerLeft.decline.xFraction)

    val large = IncomingCallLayoutConfig.fromPreset(IncomingCallLayoutPreset.LARGE_ACCESSIBLE)
    assertTrue(large.answer.sizeDp >= 80f)
    assertTrue(large.decline.sizeDp >= 80f)
    assertFalse(large.isAnswerLeftOfDecline())
    assertTrue(large.ignore.yFraction < large.answer.yFraction)

    val vertical = IncomingCallLayoutConfig.fromPreset(IncomingCallLayoutPreset.VERTICAL_STACK)
    assertEquals(0.50f, vertical.answer.xFraction, 0.0001f)
    assertEquals(0.50f, vertical.ignore.xFraction, 0.0001f)
    assertEquals(0.50f, vertical.decline.xFraction, 0.0001f)
    assertTrue(vertical.answer.yFraction < vertical.ignore.yFraction)
    assertTrue(vertical.ignore.yFraction < vertical.decline.yFraction)
    // Equal X counts as answer <= decline
    assertTrue(vertical.isAnswerLeftOfDecline())

    IncomingCallLayoutPreset.values().forEach { preset ->
      val cfg = IncomingCallLayoutConfig.fromPreset(preset)
      assertEquals(cfg, cfg.sanitized())
      assertTrue(cfg.answer.visible)
      assertTrue(cfg.decline.visible)
    }
  }

  @Test
  fun buttonSanitized_clampsNaNInfinityOutOfBoundsAndForcesOpaqueAlpha() {
    val broken = CallButtonLayoutConfig(
      xFraction = Float.NaN,
      yFraction = Float.POSITIVE_INFINITY,
      sizeDp = Float.NEGATIVE_INFINITY,
      colorArgb = 0x00123456L,
      visible = false,
    )
    val safeAlways = broken.sanitized(alwaysVisible = true)
    assertEquals(0.5f, safeAlways.xFraction, 0.0001f)
    assertEquals(0.85f, safeAlways.yFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.DEFAULT_PRIMARY_SIZE_DP, safeAlways.sizeDp, 0.0001f)
    assertEquals(0xFF123456L, safeAlways.colorArgb)
    assertTrue(safeAlways.visible)

    val safeOptional = broken.sanitized(alwaysVisible = false)
    assertFalse(safeOptional.visible)

    val clampedLow = CallButtonLayoutConfig(-5f, -5f, 1f, 0x00000000L).sanitized()
    assertEquals(CallButtonLayoutConfig.MIN_FRACTION, clampedLow.xFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MIN_FRACTION, clampedLow.yFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MIN_SIZE_DP, clampedLow.sizeDp, 0.0001f)
    assertEquals(0xFF000000L, clampedLow.colorArgb)

    val clampedHigh = CallButtonLayoutConfig(5f, 5f, 999f, 0x12FFFFFFL).sanitized()
    assertEquals(CallButtonLayoutConfig.MAX_FRACTION, clampedHigh.xFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MAX_FRACTION, clampedHigh.yFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MAX_SIZE_DP, clampedHigh.sizeDp, 0.0001f)
    assertEquals(0xFFFFFFFFL, clampedHigh.colorArgb)
  }

  @Test
  fun updateButton_cannotHideAnswerOrDeclineButCanHideIgnore() {
    val base = IncomingCallLayoutConfig.Default
    val triedHideAnswer = base.updateButton(IncomingCallButtonId.ANSWER) { it.copy(visible = false, sizeDp = 500f) }
    assertTrue(triedHideAnswer.button(IncomingCallButtonId.ANSWER).visible)
    assertEquals(CallButtonLayoutConfig.MAX_SIZE_DP, triedHideAnswer.answer.sizeDp, 0.0001f)

    val triedHideDecline = base.updateButton(IncomingCallButtonId.DECLINE) { it.copy(visible = false, xFraction = -1f) }
    assertTrue(triedHideDecline.button(IncomingCallButtonId.DECLINE).visible)
    assertEquals(CallButtonLayoutConfig.MIN_FRACTION, triedHideDecline.decline.xFraction, 0.0001f)

    val hiddenIgnore = base.updateButton(IncomingCallButtonId.IGNORE) { it.copy(visible = false) }
    assertFalse(hiddenIgnore.button(IncomingCallButtonId.IGNORE).visible)
  }

  @Test
  fun codecRoundTrip_preservesCustomPositionsColorsAndClampsOutOfRangeValues() {
    val custom = ScreenLayoutsConfig(
      incomingCall = IncomingCallLayoutConfig(
        answer = CallButtonLayoutConfig(0.75f, 0.30f, 92f, 0xFF10B981L, visible = true),
        ignore = CallButtonLayoutConfig(0.50f, 0.50f, 54f, 0xFF2563EBL, visible = false),
        decline = CallButtonLayoutConfig(0.25f, 0.72f, 84f, 0xFFE11D48L, visible = true),
        showLabels = false,
      ),
    )
    val json = InterfaceLayoutCodec.encode(custom)
    val decoded = InterfaceLayoutCodec.decode(json)

    assertEquals(ScreenLayoutsConfig.CURRENT_VERSION, decoded.version)
    assertEquals(0.75f, decoded.incomingCall.answer.xFraction, 0.001f)
    assertEquals(0.30f, decoded.incomingCall.answer.yFraction, 0.001f)
    assertEquals(92f, decoded.incomingCall.answer.sizeDp, 0.001f)
    assertEquals(0xFF10B981L, decoded.incomingCall.answer.colorArgb)
    assertFalse(decoded.incomingCall.ignore.visible)
    assertFalse(decoded.incomingCall.showLabels)
    assertFalse(decoded.incomingCall.isAnswerLeftOfDecline())

    // Standalone incomingCall codec
    val standaloneJson = InterfaceLayoutCodec.encodeIncomingCall(custom.incomingCall)
    val standaloneDecoded = InterfaceLayoutCodec.decodeIncomingCall(standaloneJson)
    assertEquals(0.75f, standaloneDecoded.answer.xFraction, 0.001f)
    assertFalse(standaloneDecoded.ignore.visible)
    assertFalse(standaloneDecoded.showLabels)
  }

  @Test
  fun codec_rejectsMalformedOversizedAndHostilePayloadsSafely() {
    val hostileJson = """
      {
        "version": 999,
        "incomingCall": {
          "showLabels": true,
          "answer": { "x": -99.0, "y": 50.0, "sizeDp": 500.0, "colorArgb": 16711680, "visible": false },
          "decline": { "x": 0.5, "y": 0.5, "sizeDp": 2.0, "colorArgb": 255, "visible": false }
        }
      }
    """.trimIndent()
    val safe = InterfaceLayoutCodec.decode(hostileJson)
    assertEquals(ScreenLayoutsConfig.CURRENT_VERSION, safe.version)
    assertTrue(safe.incomingCall.answer.visible)
    assertTrue(safe.incomingCall.decline.visible)
    assertEquals(CallButtonLayoutConfig.MIN_FRACTION, safe.incomingCall.answer.xFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MAX_FRACTION, safe.incomingCall.answer.yFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MAX_SIZE_DP, safe.incomingCall.answer.sizeDp, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MIN_SIZE_DP, safe.incomingCall.decline.sizeDp, 0.0001f)
    assertEquals(0xFFFF0000L, safe.incomingCall.answer.colorArgb)
    // Omitted ignore button falls back to default ignore
    assertEquals(IncomingCallLayoutConfig.DefaultIgnore, safe.incomingCall.ignore)

    assertEquals(ScreenLayoutsConfig.Default, InterfaceLayoutCodec.decode("not-json"))
    assertEquals(ScreenLayoutsConfig.Default, InterfaceLayoutCodec.decode(null))
    assertEquals(IncomingCallLayoutConfig.Default, InterfaceLayoutCodec.decodeIncomingCall("not-json"))
    assertEquals(IncomingCallLayoutConfig.Default, InterfaceLayoutCodec.decodeIncomingCall(null))
    assertNull(InterfaceLayoutCodec.decodeOrNull("not-json"))
    assertNull(InterfaceLayoutCodec.decodeOrNull("{}"))
    assertNull(InterfaceLayoutCodec.decodeOrNull(""))
    assertNull(InterfaceLayoutCodec.decodeOrNull("{\"incomingCall\":\"not-an-object\"}"))

    // Oversized > 16KB payload is rejected cleanly
    val hugePayload = "{\"incomingCall\":{\"pad\":\"${"x".repeat(20_000)}\"}}"
    assertNull(InterfaceLayoutCodec.decodeOrNull(hugePayload))
    assertEquals(IncomingCallLayoutConfig.Default, InterfaceLayoutCodec.decodeIncomingCall(hugePayload))
  }

  @Test
  fun snapPosition_snapsToCenterClosestSiblingRespectsDisableAndHandlesNonFinite() {
    // Center + baseline snap
    val snapCenter = InterfaceLayoutMath.snapPosition(
      rawX = 0.51f,
      rawY = 0.84f,
      siblingPoints = listOf(0.20f to 0.85f),
      enableSnap = true,
    )
    assertEquals(0.50f, snapCenter.xFraction, 0.0001f)
    assertEquals(0.85f, snapCenter.yFraction, 0.0001f)
    assertEquals(0.50f, snapCenter.guideX!!, 0.0001f)
    assertEquals(0.85f, snapCenter.guideY!!, 0.0001f)

    // Snaps to closest sibling when two siblings are within threshold
    val snapSibling = InterfaceLayoutMath.snapPosition(
      rawX = 0.315f,
      rawY = 0.605f,
      siblingPoints = listOf(0.29f to 0.60f, 0.32f to 0.62f),
      enableSnap = true,
    )
    assertEquals(0.32f, snapSibling.xFraction, 0.0001f)
    assertEquals(0.60f, snapSibling.yFraction, 0.0001f)

    // Free drop outside snap threshold produces no guides
    val freeDrop = InterfaceLayoutMath.snapPosition(
      rawX = 0.33f,
      rawY = 0.42f,
      siblingPoints = listOf(0.80f to 0.85f),
      enableSnap = true,
    )
    assertEquals(0.33f, freeDrop.xFraction, 0.0001f)
    assertEquals(0.42f, freeDrop.yFraction, 0.0001f)
    assertNull(freeDrop.guideX)
    assertNull(freeDrop.guideY)

    // Snap disabled returns clamped raw coords without guides
    val disabled = InterfaceLayoutMath.snapPosition(
      rawX = 0.505f,
      rawY = 0.848f,
      siblingPoints = listOf(0.50f to 0.85f),
      enableSnap = false,
    )
    assertEquals(0.505f, disabled.xFraction, 0.0001f)
    assertEquals(0.848f, disabled.yFraction, 0.0001f)
    assertNull(disabled.guideX)
    assertNull(disabled.guideY)

    // Non-finite inputs recover safely
    val recovered = InterfaceLayoutMath.snapPosition(Float.NaN, Float.NEGATIVE_INFINITY, emptyList(), enableSnap = false)
    assertEquals(0.5f, recovered.xFraction, 0.0001f)
    assertEquals(0.85f, recovered.yFraction, 0.0001f)
  }

  @Test
  fun colorContrastAndHsvConversion_coverFullColorWheelAndGrayscale() {
    assertEquals(0xFFFFFFFFL, InterfaceLayoutMath.contrastingIconArgb(IncomingCallLayoutConfig.COLOR_ANSWER_GREEN))
    assertEquals(0xFFFFFFFFL, InterfaceLayoutMath.contrastingIconArgb(IncomingCallLayoutConfig.COLOR_DECLINE_RED))
    assertEquals(0xFFFFFFFFL, InterfaceLayoutMath.contrastingIconArgb(0xFF000000L))
    assertEquals(0xFF111318L, InterfaceLayoutMath.contrastingIconArgb(0xFFF3F4F6L))
    assertEquals(0xFF111318L, InterfaceLayoutMath.contrastingIconArgb(0xFFFFFFFFL))

    // Every built-in swatch is opaque and has a deterministic contrasting icon color
    assertTrue(InterfaceLayoutMath.SWATCH_COLORS.size >= 12)
    InterfaceLayoutMath.SWATCH_COLORS.forEach { swatch ->
      assertEquals(0xFF000000L, swatch and 0xFF000000L)
      val tint = InterfaceLayoutMath.contrastingIconArgb(swatch)
      assertTrue(tint == 0xFFFFFFFFL || tint == 0xFF111318L)
    }

    // Round-trip across all 6 HSV hue sectors
    val sectors = listOf(0f, 30f, 60f, 120f, 180f, 240f, 300f, 330f)
    sectors.forEach { hue ->
      val argb = InterfaceLayoutMath.hsvToOpaqueArgb(hue, 0.8f, 0.9f)
      assertEquals(0xFF000000L, argb and 0xFF000000L)
      val (rh, rs, rv) = InterfaceLayoutMath.argbToHsv(argb)
      assertEquals("hue=$hue", hue, rh, 1.5f)
      assertEquals("sat for hue=$hue", 0.8f, rs, 0.02f)
      assertEquals("val for hue=$hue", 0.9f, rv, 0.02f)
    }

    // Negative and >360 hues wrap cleanly
    assertEquals(
      InterfaceLayoutMath.hsvToOpaqueArgb(300f, 1f, 1f),
      InterfaceLayoutMath.hsvToOpaqueArgb(-60f, 1f, 1f),
    )
    assertEquals(
      InterfaceLayoutMath.hsvToOpaqueArgb(60f, 1f, 1f),
      InterfaceLayoutMath.hsvToOpaqueArgb(420f, 1f, 1f),
    )

    // Grayscale and pure black
    val (gh, gs, gv) = InterfaceLayoutMath.argbToHsv(0xFF808080L)
    assertEquals(0f, gh, 0.01f)
    assertEquals(0f, gs, 0.01f)
    assertNotEquals(0f, gv)

    val (bh, bs, bv) = InterfaceLayoutMath.argbToHsv(0xFF000000L)
    assertEquals(0f, bh, 0.01f)
    assertEquals(0f, bs, 0.01f)
    assertEquals(0f, bv, 0.01f)
  }
}
