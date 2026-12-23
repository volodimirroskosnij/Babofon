package com.babofon.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    assertEquals(IncomingCallLayoutConfig.COLOR_DECLINE_RED, def.decline.colorArgb)
    assertTrue(def.answer.visible)
    assertTrue(def.ignore.visible)
    assertTrue(def.decline.visible)
    assertTrue(def.showLabels)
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

    assertEquals(0.75f, decoded.incomingCall.answer.xFraction, 0.001f)
    assertEquals(0.30f, decoded.incomingCall.answer.yFraction, 0.001f)
    assertEquals(92f, decoded.incomingCall.answer.sizeDp, 0.001f)
    assertEquals(0xFF10B981L, decoded.incomingCall.answer.colorArgb)
    assertFalse(decoded.incomingCall.ignore.visible)
    assertFalse(decoded.incomingCall.showLabels)
    assertFalse(decoded.incomingCall.isAnswerLeftOfDecline())

    // Malicious / malformed JSON never crashes and cannot hide answer/decline or escape screen bounds
    val hostileJson = """
      {
        "version": 1,
        "incomingCall": {
          "showLabels": true,
          "answer": { "x": -99.0, "y": 50.0, "sizeDp": 500.0, "colorArgb": 16711680, "visible": false },
          "decline": { "x": 0.5, "y": 0.5, "sizeDp": 2.0, "colorArgb": 255, "visible": false }
        }
      }
    """.trimIndent()
    val safe = InterfaceLayoutCodec.decode(hostileJson)
    assertTrue(safe.incomingCall.answer.visible)
    assertTrue(safe.incomingCall.decline.visible)
    assertEquals(CallButtonLayoutConfig.MIN_FRACTION, safe.incomingCall.answer.xFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MAX_FRACTION, safe.incomingCall.answer.yFraction, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MAX_SIZE_DP, safe.incomingCall.answer.sizeDp, 0.0001f)
    assertEquals(CallButtonLayoutConfig.MIN_SIZE_DP, safe.incomingCall.decline.sizeDp, 0.0001f)
    assertEquals(0xFFFF0000L, safe.incomingCall.answer.colorArgb) // forced opaque

    assertEquals(ScreenLayoutsConfig.Default, InterfaceLayoutCodec.decode("not-json"))
    assertNull(InterfaceLayoutCodec.decodeOrNull("not-json"))
    assertNull(InterfaceLayoutCodec.decodeOrNull("{}"))
    assertNull(InterfaceLayoutCodec.decodeOrNull(""))
    assertNotNull(InterfaceLayoutCodec.decodeOrNull(json))
  }

  @Test
  fun presetsAndSnapMath_workCorrectly() {
    val swapped = IncomingCallLayoutConfig.fromPreset(IncomingCallLayoutPreset.ANSWER_LEFT)
    assertTrue(swapped.isAnswerLeftOfDecline())

    val large = IncomingCallLayoutConfig.fromPreset(IncomingCallLayoutPreset.LARGE_ACCESSIBLE)
    assertTrue(large.answer.sizeDp >= 80f)
    assertFalse(large.isAnswerLeftOfDecline())

    val snapCenter = InterfaceLayoutMath.snapPosition(
      rawX = 0.51f,
      rawY = 0.84f,
      siblingPoints = listOf(0.20f to 0.85f),
      enableSnap = true,
    )
    assertEquals(0.50f, snapCenter.xFraction, 0.0001f)
    assertEquals(0.85f, snapCenter.yFraction, 0.0001f)
    assertNotNull(snapCenter.guideX)
    assertNotNull(snapCenter.guideY)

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
  }

  @Test
  fun colorContrastAndHsvConversion_areConsistent() {
    assertEquals(0xFFFFFFFFL, InterfaceLayoutMath.contrastingIconArgb(IncomingCallLayoutConfig.COLOR_ANSWER_GREEN))
    assertEquals(0xFFFFFFFFL, InterfaceLayoutMath.contrastingIconArgb(IncomingCallLayoutConfig.COLOR_DECLINE_RED))
    assertEquals(0xFF111318L, InterfaceLayoutMath.contrastingIconArgb(0xFFF3F4F6L))

    val green = InterfaceLayoutMath.hsvToOpaqueArgb(120f, 1f, 1f)
    assertEquals(0xFF00FF00L, green)
    val (h, s, v) = InterfaceLayoutMath.argbToHsv(green)
    assertEquals(120f, h, 0.5f)
    assertEquals(1f, s, 0.01f)
    assertEquals(1f, v, 0.01f)
  }
}
