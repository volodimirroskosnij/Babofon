package com.babofon.app.feature.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCropMathTest {

  @Test
  fun minScale_fillsSquareCropBoxForSquareLandscapeAndPortraitImages() {
    assertEquals(0.8f, PhotoCropMath.minScale(imageWidth = 1000, imageHeight = 1000, cropSizePx = 800f), 0.0001f)

    val landscapeScale = PhotoCropMath.minScale(imageWidth = 2000, imageHeight = 1000, cropSizePx = 800f)
    assertEquals(0.8f, landscapeScale, 0.0001f)
    assertEquals(800f, 1000 * landscapeScale, 0.01f)

    val portraitScale = PhotoCropMath.minScale(imageWidth = 1000, imageHeight = 2000, cropSizePx = 800f)
    assertEquals(0.8f, portraitScale, 0.0001f)
    assertEquals(800f, 1000 * portraitScale, 0.01f)
  }

  @Test
  fun computeSourceCropRect_centerLandscapeAndPannedEdgesStayInBounds() {
    val centerCrop = PhotoCropMath.computeSourceCropRect(
      imageWidth = 2000,
      imageHeight = 1000,
      cropSizePx = 800f,
      userZoom = 1f,
      offsetX = 0f,
      offsetY = 0f,
    )
    assertEquals(CropPixelRect(left = 500, top = 0, size = 1000), centerCrop)

    val leftEdgeCrop = PhotoCropMath.computeSourceCropRect(
      imageWidth = 2000,
      imageHeight = 1000,
      cropSizePx = 800f,
      userZoom = 1f,
      offsetX = 9999f,
      offsetY = 9999f,
    )
    assertEquals(CropPixelRect(left = 0, top = 0, size = 1000), leftEdgeCrop)

    val rightEdgeCrop = PhotoCropMath.computeSourceCropRect(
      imageWidth = 2000,
      imageHeight = 1000,
      cropSizePx = 800f,
      userZoom = 1f,
      offsetX = -9999f,
      offsetY = -9999f,
    )
    assertEquals(CropPixelRect(left = 1000, top = 0, size = 1000), rightEdgeCrop)
  }

  @Test
  fun computeSourceCropRect_handlesExtremeAspectRatiosAndZoomClamping() {
    val panorama = PhotoCropMath.computeSourceCropRect(
      imageWidth = 4000,
      imageHeight = 400,
      cropSizePx = 600f,
      userZoom = 1f,
      offsetX = 0f,
      offsetY = 0f,
    )
    assertEquals(CropPixelRect(left = 1800, top = 0, size = 400), panorama)

    val tall = PhotoCropMath.computeSourceCropRect(
      imageWidth = 400,
      imageHeight = 4000,
      cropSizePx = 600f,
      userZoom = 99f, // clamps to MAX_ZOOM (5f)
      offsetX = -50_000f,
      offsetY = -50_000f,
    )
    assertEquals(80, tall.size)
    assertEquals(320, tall.left)
    assertEquals(3920, tall.top)

    // Zoom below 1f clamps to 1f
    val underZoom = PhotoCropMath.computeSourceCropRect(1600, 1200, 800f, userZoom = 0.2f, offsetX = 0f, offsetY = 0f)
    assertEquals(1200, underZoom.size)
  }

  @Test
  fun computeSourceCropRect_zoomInReducesCroppedSideAndRespectsBounds() {
    val zoomed = PhotoCropMath.computeSourceCropRect(
      imageWidth = 1600,
      imageHeight = 1200,
      cropSizePx = 800f,
      userZoom = 2f,
      offsetX = 0f,
      offsetY = 0f,
    )
    assertEquals(600, zoomed.size)
    assertEquals(500, zoomed.left)
    assertEquals(300, zoomed.top)
    assertTrue(zoomed.left + zoomed.size <= 1600)
    assertTrue(zoomed.top + zoomed.size <= 1200)
  }

  @Test
  fun defensiveInputsAndClampOffsets_neverProduceOutOfBoundsOrCrash() {
    assertEquals(1f, PhotoCropMath.minScale(0, 100, 800f), 0.0001f)
    assertEquals(1f, PhotoCropMath.minScale(100, -10, 800f), 0.0001f)
    assertEquals(1f, PhotoCropMath.minScale(100, 100, 0f), 0.0001f)

    assertEquals(0f to 0f, PhotoCropMath.clampOffsets(0, 100, 800f, 1f, 50f, 50f))
    assertEquals(0f to 0f, PhotoCropMath.clampOffsets(100, 100, 800f, 0f, 50f, 50f))
    val (cx, cy) = PhotoCropMath.clampOffsets(2000, 1000, 800f, 0.8f, 999f, -999f)
    assertEquals(400f, cx, 0.01f)
    assertEquals(0f, cy, 0.01f)

    assertEquals(CropPixelRect(0, 0, 1), PhotoCropMath.computeSourceCropRect(0, 0, 800f, 1f, 0f, 0f))
    assertEquals(CropPixelRect(500, 0, 1000), PhotoCropMath.computeSourceCropRect(2000, 1000, 0f, 1f, 0f, 0f))
  }

  @Test
  fun targetOutputSize_clampsBetweenMinAndMax() {
    assertEquals(512, PhotoCropMath.targetOutputSize(-50))
    assertEquals(512, PhotoCropMath.targetOutputSize(240))
    assertEquals(640, PhotoCropMath.targetOutputSize(640))
    assertEquals(800, PhotoCropMath.targetOutputSize(1600))
  }
}
