package com.babofon.app.feature.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCropMathTest {

  @Test
  fun minScale_fillsSquareCropBoxForLandscapeAndPortraitImages() {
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

    // Panning image right (+400px) reveals the left side of the source image.
    val leftEdgeCrop = PhotoCropMath.computeSourceCropRect(
      imageWidth = 2000,
      imageHeight = 1000,
      cropSizePx = 800f,
      userZoom = 1f,
      offsetX = 9999f,
      offsetY = 9999f,
    )
    assertEquals(CropPixelRect(left = 0, top = 0, size = 1000), leftEdgeCrop)

    // Panning image left (-400px) reveals the right side of the source image.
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
  fun targetOutputSize_clampsBetweenMinAndMax() {
    assertEquals(512, PhotoCropMath.targetOutputSize(240))
    assertEquals(640, PhotoCropMath.targetOutputSize(640))
    assertEquals(800, PhotoCropMath.targetOutputSize(1600))
  }
}
