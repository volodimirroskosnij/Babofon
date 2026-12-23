package com.babofon.app.core.common

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface

object AppBitmapCompat {

  fun decodeSampledBitmap(
    resolver: ContentResolver,
    uri: Uri,
    maxDimPx: Int,
  ): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val decoded = runCatching {
        val source = ImageDecoder.createSource(resolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
          val width = info.size.width
          val height = info.size.height
          if (maxDimPx > 0 && (width > maxDimPx || height > maxDimPx)) {
            val ratio = minOf(maxDimPx.toFloat() / width, maxDimPx.toFloat() / height)
            decoder.setTargetSize(
              (width * ratio).toInt().coerceAtLeast(1),
              (height * ratio).toInt().coerceAtLeast(1),
            )
          }
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
          decoder.isMutableRequired = false
        }
      }.getOrNull()
      if (decoded != null) return decoded
    }
    return runCatching {
      decodeLegacySampledBitmap(resolver, uri, maxDimPx)
    }.getOrNull()
  }

  private fun decodeLegacySampledBitmap(
    resolver: ContentResolver,
    uri: Uri,
    maxDimPx: Int,
  ): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { stream ->
      BitmapFactory.decodeStream(stream, null, bounds)
    }
    val rawW = bounds.outWidth
    val rawH = bounds.outHeight
    if (rawW <= 0 || rawH <= 0) return null

    var sampleSize = 1
    if (maxDimPx > 0) {
      while (rawW / (sampleSize * 2) >= maxDimPx || rawH / (sampleSize * 2) >= maxDimPx) {
        sampleSize *= 2
      }
    }

    val decodeOpts = BitmapFactory.Options().apply {
      inSampleSize = sampleSize
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = resolver.openInputStream(uri)?.use { stream ->
      BitmapFactory.decodeStream(stream, null, decodeOpts)
    } ?: return null

    val exifOrientation = runCatching {
      resolver.openInputStream(uri)?.use { stream ->
        ExifInterface(stream).getAttributeInt(
          ExifInterface.TAG_ORIENTATION,
          ExifInterface.ORIENTATION_NORMAL,
        )
      }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

    val rotated = applyExifOrientation(decoded, exifOrientation)
    if (rotated !== decoded) {
      decoded.recycle()
    }

    if (maxDimPx <= 0 || (rotated.width <= maxDimPx && rotated.height <= maxDimPx)) {
      return rotated
    }
    val ratio = minOf(maxDimPx.toFloat() / rotated.width, maxDimPx.toFloat() / rotated.height)
    val targetW = (rotated.width * ratio).toInt().coerceAtLeast(1)
    val targetH = (rotated.height * ratio).toInt().coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(rotated, targetW, targetH, true)
    if (scaled !== rotated) {
      rotated.recycle()
    }
    return scaled
  }

  private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
      ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
      ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
      ExifInterface.ORIENTATION_TRANSPOSE -> {
        matrix.postRotate(90f)
        matrix.preScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_TRANSVERSE -> {
        matrix.postRotate(270f)
        matrix.preScale(-1f, 1f)
      }
      else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
  }
}
