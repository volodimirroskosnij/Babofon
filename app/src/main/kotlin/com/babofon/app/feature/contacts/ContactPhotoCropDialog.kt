package com.babofon.app.feature.contacts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import com.babofon.app.core.common.AppBitmapCompat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.babofon.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

data class CropPixelRect(
  val left: Int,
  val top: Int,
  val size: Int,
)

object PhotoCropMath {
  const val MAX_ZOOM = 5f
  private const val MIN_OUTPUT_PX = 512
  private const val MAX_OUTPUT_PX = 800

  fun minScale(
    imageWidth: Int,
    imageHeight: Int,
    cropSizePx: Float,
  ): Float {
    if (imageWidth <= 0 || imageHeight <= 0 || cropSizePx <= 0f) return 1f
    return maxOf(
      cropSizePx / imageWidth.toFloat(),
      cropSizePx / imageHeight.toFloat(),
    )
  }

  fun clampOffsets(
    imageWidth: Int,
    imageHeight: Int,
    cropSizePx: Float,
    totalScale: Float,
    offsetX: Float,
    offsetY: Float,
  ): Pair<Float, Float> {
    if (imageWidth <= 0 || imageHeight <= 0 || cropSizePx <= 0f || totalScale <= 0f) {
      return 0f to 0f
    }
    val maxX = ((imageWidth * totalScale - cropSizePx) / 2f).coerceAtLeast(0f)
    val maxY = ((imageHeight * totalScale - cropSizePx) / 2f).coerceAtLeast(0f)
    return offsetX.coerceIn(-maxX, maxX) to offsetY.coerceIn(-maxY, maxY)
  }

  fun computeSourceCropRect(
    imageWidth: Int,
    imageHeight: Int,
    cropSizePx: Float,
    userZoom: Float,
    offsetX: Float,
    offsetY: Float,
  ): CropPixelRect {
    if (imageWidth <= 0 || imageHeight <= 0) {
      return CropPixelRect(0, 0, 1)
    }
    val maxSquare = minOf(imageWidth, imageHeight)
    if (cropSizePx <= 0f) {
      return CropPixelRect(
        left = (imageWidth - maxSquare) / 2,
        top = (imageHeight - maxSquare) / 2,
        size = maxSquare,
      )
    }
    val clampedZoom = userZoom.coerceIn(1f, MAX_ZOOM)
    val totalScale = minScale(imageWidth, imageHeight, cropSizePx) * clampedZoom
    val (clampedX, clampedY) = clampOffsets(
      imageWidth = imageWidth,
      imageHeight = imageHeight,
      cropSizePx = cropSizePx,
      totalScale = totalScale,
      offsetX = offsetX,
      offsetY = offsetY,
    )
    val rawSide = (cropSizePx / totalScale).coerceIn(1f, maxSquare.toFloat())
    val sideInt = rawSide.roundToInt().coerceIn(1, maxSquare)
    val rawLeft = imageWidth / 2f - (clampedX + cropSizePx / 2f) / totalScale
    val rawTop = imageHeight / 2f - (clampedY + cropSizePx / 2f) / totalScale
    val leftInt = rawLeft.roundToInt().coerceIn(0, (imageWidth - sideInt).coerceAtLeast(0))
    val topInt = rawTop.roundToInt().coerceIn(0, (imageHeight - sideInt).coerceAtLeast(0))
    return CropPixelRect(left = leftInt, top = topInt, size = sideInt)
  }

  fun targetOutputSize(cropSourceSidePx: Int): Int =
    cropSourceSidePx.coerceIn(MIN_OUTPUT_PX, MAX_OUTPUT_PX)
}

@Composable
fun ContactPhotoCropDialog(
  sourceUri: Uri,
  onDismiss: () -> Unit,
  onCropped: (Uri) -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  val uriKey = sourceUri.toString()
  var sourceBitmap by remember(uriKey) { mutableStateOf<Bitmap?>(null) }
  var isLoading by remember(uriKey) { mutableStateOf(true) }
  var loadFailed by remember(uriKey) { mutableStateOf(false) }
  var saveFailed by remember(uriKey) { mutableStateOf(false) }
  var isSaving by remember { mutableStateOf(false) }

  var userZoom by androidx.compose.runtime.saveable.rememberSaveable(uriKey) { mutableFloatStateOf(1f) }
  var offsetX by androidx.compose.runtime.saveable.rememberSaveable(uriKey) { mutableFloatStateOf(0f) }
  var offsetY by androidx.compose.runtime.saveable.rememberSaveable(uriKey) { mutableFloatStateOf(0f) }
  var measuredCropSizePx by remember(uriKey) { mutableFloatStateOf(0f) }

  LaunchedEffect(uriKey) {
    isLoading = true
    loadFailed = false
    saveFailed = false
    sourceBitmap = null
    val decoded = withContext(Dispatchers.IO) {
      decodeBitmapForCropping(context, sourceUri)
    }
    sourceBitmap = decoded
    isLoading = false
    loadFailed = decoded == null
  }

  Dialog(
    onDismissRequest = { if (!isSaving) onDismiss() },
    properties = DialogProperties(
      usePlatformDefaultWidth = false,
      decorFitsSystemWindows = false,
    ),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize(),
      color = Color(0xFF0E1013),
      contentColor = Color.White,
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .systemBarsPadding(),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = { if (!isSaving) onDismiss() },
            enabled = !isSaving,
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_close),
              contentDescription = stringResource(R.string.contact_cancel),
              tint = Color.White,
            )
          }
          Spacer(Modifier.width(4.dp))
          Text(
            text = stringResource(R.string.contact_photo_crop_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          TextButton(
            enabled = sourceBitmap != null && measuredCropSizePx > 0f && !isLoading && !isSaving,
            onClick = {
              val bitmap = sourceBitmap ?: return@TextButton
              val cropStageSize = measuredCropSizePx
              if (cropStageSize <= 0f) return@TextButton
              isSaving = true
              saveFailed = false
              scope.launch {
                val croppedUri = withContext(Dispatchers.IO) {
                  val rect = PhotoCropMath.computeSourceCropRect(
                    imageWidth = bitmap.width,
                    imageHeight = bitmap.height,
                    cropSizePx = cropStageSize,
                    userZoom = userZoom,
                    offsetX = offsetX,
                    offsetY = offsetY,
                  )
                  writeCroppedSquareJpeg(context, bitmap, rect)
                }
                isSaving = false
                if (croppedUri != null) {
                  onCropped(croppedUri)
                } else {
                  saveFailed = true
                }
              }
            },
          ) {
            if (isSaving) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = Color.White,
              )
            } else {
              Text(
                text = stringResource(R.string.contact_photo_crop_done),
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }

        BoxWithConstraints(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
          contentAlignment = Alignment.Center,
        ) {
          val bitmap = sourceBitmap
          when {
            isLoading -> CircularProgressIndicator(color = Color.White)
            loadFailed || bitmap == null -> Text(
              text = stringResource(R.string.contact_photo_crop_error),
              color = Color.White.copy(alpha = 0.8f),
              modifier = Modifier.padding(24.dp),
            )
            else -> {
              val stageW = constraints.maxWidth.toFloat()
              val stageH = constraints.maxHeight.toFloat()
              val cropSizePx = (minOf(stageW, stageH) * 0.86f).coerceAtLeast(64f)
              LaunchedEffect(cropSizePx, bitmap.width, bitmap.height) {
                measuredCropSizePx = cropSizePx
                val minScale = PhotoCropMath.minScale(bitmap.width, bitmap.height, cropSizePx)
                val (cx, cy) = PhotoCropMath.clampOffsets(
                  imageWidth = bitmap.width,
                  imageHeight = bitmap.height,
                  cropSizePx = cropSizePx,
                  totalScale = minScale * userZoom,
                  offsetX = offsetX,
                  offsetY = offsetY,
                )
                offsetX = cx
                offsetY = cy
              }

              val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
              val minScale = remember(bitmap.width, bitmap.height, cropSizePx) {
                PhotoCropMath.minScale(bitmap.width, bitmap.height, cropSizePx)
              }

              Box(
                modifier = Modifier
                  .fillMaxSize()
                  .pointerInput(bitmap.width, bitmap.height, cropSizePx, stageW, stageH) {
                    val stageCenter = Offset(stageW / 2f, stageH / 2f)
                    detectTransformGestures { centroid, pan, zoom, _ ->
                      if (saveFailed) saveFailed = false
                      val oldScale = minScale * userZoom
                      val nextZoom = (userZoom * zoom).coerceIn(1f, PhotoCropMath.MAX_ZOOM)
                      val nextScale = minScale * nextZoom
                      val ratio = nextScale / oldScale
                      val centroidRel = centroid - stageCenter
                      val rawX = (offsetX - centroidRel.x) * ratio + centroidRel.x + pan.x
                      val rawY = (offsetY - centroidRel.y) * ratio + centroidRel.y + pan.y
                      val (clampedX, clampedY) = PhotoCropMath.clampOffsets(
                        imageWidth = bitmap.width,
                        imageHeight = bitmap.height,
                        cropSizePx = cropSizePx,
                        totalScale = nextScale,
                        offsetX = rawX,
                        offsetY = rawY,
                      )
                      userZoom = nextZoom
                      offsetX = clampedX
                      offsetY = clampedY
                    }
                  },
              ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                  val totalScale = minScale * userZoom
                  val drawW = bitmap.width * totalScale
                  val drawH = bitmap.height * totalScale
                  val drawLeft = size.width / 2f + offsetX - drawW / 2f
                  val drawTop = size.height / 2f + offsetY - drawH / 2f

                  clipRect {
                    drawImage(
                      image = imageBitmap,
                      dstOffset = IntOffset(drawLeft.roundToInt(), drawTop.roundToInt()),
                      dstSize = IntSize(drawW.roundToInt().coerceAtLeast(1), drawH.roundToInt().coerceAtLeast(1)),
                    )
                  }
                }

                Canvas(
                  modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
                ) {
                  val cropLeft = (size.width - cropSizePx) / 2f
                  val cropTop = (size.height - cropSizePx) / 2f

                  drawRect(color = Color.Black.copy(alpha = 0.6f))
                  drawRect(
                    color = Color.Transparent,
                    topLeft = Offset(cropLeft, cropTop),
                    size = Size(cropSizePx, cropSizePx),
                    blendMode = BlendMode.Clear,
                  )

                  val third = cropSizePx / 3f
                  val gridColor = Color.White.copy(alpha = 0.28f)
                  val gridStroke = 1.dp.toPx()
                  for (i in 1..2) {
                    val x = cropLeft + third * i
                    val y = cropTop + third * i
                    drawLine(
                      color = gridColor,
                      start = Offset(x, cropTop),
                      end = Offset(x, cropTop + cropSizePx),
                      strokeWidth = gridStroke,
                    )
                    drawLine(
                      color = gridColor,
                      start = Offset(cropLeft, y),
                      end = Offset(cropLeft + cropSizePx, y),
                      strokeWidth = gridStroke,
                    )
                  }

                  drawCircle(
                    color = Color.White.copy(alpha = 0.68f),
                    radius = cropSizePx / 2f,
                    center = Offset(size.width / 2f, size.height / 2f),
                    style = Stroke(
                      width = 1.5.dp.toPx(),
                      pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)),
                    ),
                  )

                  drawRect(
                    color = Color.White,
                    topLeft = Offset(cropLeft, cropTop),
                    size = Size(cropSizePx, cropSizePx),
                    style = Stroke(width = 2.dp.toPx()),
                  )
                }

                if (saveFailed) {
                  Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                      .align(Alignment.TopCenter)
                      .padding(horizontal = 20.dp, vertical = 12.dp),
                  ) {
                    Text(
                      text = stringResource(R.string.contact_save_error),
                      style = MaterialTheme.typography.bodySmall,
                      modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                  }
                }
              }
            }
          }
        }

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = stringResource(R.string.contact_photo_crop_hint),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.75f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = stringResource(R.string.contact_photo_crop_zoom),
              style = MaterialTheme.typography.labelMedium,
              color = Color.White.copy(alpha = 0.85f),
            )
            Slider(
              value = userZoom,
              onValueChange = { nextZoom ->
                val clampedZoom = nextZoom.coerceIn(1f, PhotoCropMath.MAX_ZOOM)
                val bitmap = sourceBitmap
                if (bitmap != null && measuredCropSizePx > 0f) {
                  val scale = PhotoCropMath.minScale(bitmap.width, bitmap.height, measuredCropSizePx) * clampedZoom
                  val (cx, cy) = PhotoCropMath.clampOffsets(
                    imageWidth = bitmap.width,
                    imageHeight = bitmap.height,
                    cropSizePx = measuredCropSizePx,
                    totalScale = scale,
                    offsetX = offsetX,
                    offsetY = offsetY,
                  )
                  offsetX = cx
                  offsetY = cy
                }
                userZoom = clampedZoom
              },
              valueRange = 1f..PhotoCropMath.MAX_ZOOM,
              enabled = sourceBitmap != null && !isSaving,
              colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
              ),
              modifier = Modifier.weight(1f),
            )
            TextButton(
              enabled = sourceBitmap != null && !isSaving &&
                (userZoom > 1.001f || offsetX != 0f || offsetY != 0f),
              onClick = {
                userZoom = 1f
                offsetX = 0f
                offsetY = 0f
              },
            ) {
              Text(
                text = stringResource(R.string.contact_photo_crop_reset),
                color = MaterialTheme.colorScheme.primary,
              )
            }
          }
        }
      }
    }
  }
}

private fun decodeBitmapForCropping(context: Context, uri: Uri): Bitmap? =
  AppBitmapCompat.decodeSampledBitmap(
    resolver = context.contentResolver,
    uri = uri,
    maxDimPx = 2048,
  )

private fun writeCroppedSquareJpeg(
  context: Context,
  source: Bitmap,
  cropRect: CropPixelRect,
): Uri? = runCatching {
  val outSide = PhotoCropMath.targetOutputSize(cropRect.size)
  val outBitmap = Bitmap.createBitmap(outSide, outSide, Bitmap.Config.ARGB_8888)
  try {
    val canvas = Canvas(outBitmap)
    val srcRect = Rect(
      cropRect.left,
      cropRect.top,
      (cropRect.left + cropRect.size).coerceAtMost(source.width),
      (cropRect.top + cropRect.size).coerceAtMost(source.height),
    )
    val dstRect = Rect(0, 0, outSide, outSide)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(source, srcRect, dstRect, paint)

    val cacheDir = context.cacheDir
    cacheDir.listFiles { file ->
      file.name.startsWith("cropped_contact_") &&
        file.name.endsWith(".jpg") &&
        System.currentTimeMillis() - file.lastModified() > 60 * 60 * 1000L
    }?.forEach { it.delete() }

    val outFile = File(cacheDir, "cropped_contact_${System.currentTimeMillis()}.jpg")
    FileOutputStream(outFile).use { stream ->
      if (!outBitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)) {
        outFile.delete()
        return@runCatching null
      }
    }
    Uri.fromFile(outFile)
  } finally {
    outBitmap.recycle()
  }
}.getOrNull()
