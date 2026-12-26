package com.babofon.app.core.designsystem

import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.babofon.app.R
import com.babofon.app.core.common.AppBitmapCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

object ContactPhotoLoader {
  private const val MAX_CACHE_BYTES = 20 * 1024 * 1024
  private const val MAX_HIGH_RES_CACHE_BYTES = 12 * 1024 * 1024
  private const val MAX_DECODE_DIM_PX = 256
  private const val MAX_HIGH_RES_DIM_PX = 960

  @OptIn(ExperimentalCoroutinesApi::class)
  private val decodeDispatcher = Dispatchers.IO.limitedParallelism(2)

  private data class CachedPhoto(val imageBitmap: ImageBitmap, val byteCount: Int)

  private val cache = object : LruCache<String, CachedPhoto>(MAX_CACHE_BYTES) {
    override fun sizeOf(key: String, value: CachedPhoto): Int = value.byteCount
  }
  private val highResCache = object : LruCache<String, CachedPhoto>(MAX_HIGH_RES_CACHE_BYTES) {
    override fun sizeOf(key: String, value: CachedPhoto): Int = value.byteCount
  }
  private val loaderScope = CoroutineScope(SupervisorJob() + decodeDispatcher)
  private val inFlight = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()
  private val inFlightHighRes = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()

  fun getCached(uri: String): ImageBitmap? = cache.get(uri)?.imageBitmap

  fun getCachedHighRes(uri: String): ImageBitmap? = highResCache.get(uri)?.imageBitmap

  private val _cacheVersion = MutableStateFlow(0)
  val cacheVersionFlow: StateFlow<Int> = _cacheVersion.asStateFlow()

  fun invalidate(uri: String?) {
    if (uri.isNullOrBlank()) return
    cache.remove(uri)
    highResCache.remove(uri)
    inFlight.remove(uri)
    inFlightHighRes.remove(uri)
    _cacheVersion.update { it + 1 }
  }

  fun clear() {
    cache.evictAll()
    highResCache.evictAll()
    inFlight.clear()
    inFlightHighRes.clear()
    _cacheVersion.update { it + 1 }
  }

  suspend fun load(context: Context, uriString: String): ImageBitmap? =
    loadInternal(context, uriString, MAX_DECODE_DIM_PX, cache, inFlight)

  suspend fun loadHighRes(
    context: Context,
    uriString: String,
    maxDimPx: Int = MAX_HIGH_RES_DIM_PX,
  ): ImageBitmap? = loadInternal(context, uriString, maxDimPx, highResCache, inFlightHighRes)

  private suspend fun loadInternal(
    context: Context,
    uriString: String,
    targetMaxDimPx: Int,
    targetCache: LruCache<String, CachedPhoto>,
    targetInFlight: ConcurrentHashMap<String, Deferred<ImageBitmap?>>,
  ): ImageBitmap? {
    targetCache.get(uriString)?.let { return it.imageBitmap }

    val existing = targetInFlight[uriString]
    if (existing != null) {
      return existing.await()
    }

    val appContext = context.applicationContext
    val job = loaderScope.async(start = CoroutineStart.LAZY) {
      val versionAtStart = _cacheVersion.value
      try {
        val parsedUri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return@async null
        val bitmap = AppBitmapCompat.decodeSampledBitmap(
          resolver = appContext.contentResolver,
          uri = parsedUri,
          maxDimPx = targetMaxDimPx,
        ) ?: return@async null
        val imageBitmap = bitmap.asImageBitmap()
        if (_cacheVersion.value == versionAtStart) {
          targetCache.put(uriString, CachedPhoto(imageBitmap, bitmap.allocationByteCount.coerceAtLeast(1)))
        }
        imageBitmap
      } catch (_: Throwable) {
        null
      }
    }
    val raced = targetInFlight.putIfAbsent(uriString, job)
    if (raced != null) {
      job.cancel()
      return raced.await()
    }
    job.invokeOnCompletion {
      targetInFlight.remove(uriString, job)
    }
    job.start()
    return job.await()
  }
}

@Composable
fun ContactAvatar(
  displayName: String,
  modifier: Modifier = Modifier,
  photoUri: String? = null,
  size: Dp = 44.dp,
) {
  val context = LocalContext.current
  val photoVersion by ContactPhotoLoader.cacheVersionFlow.collectAsStateWithLifecycle()
  val cachedBitmap = remember(photoUri, photoVersion) {
    photoUri?.takeIf { it.isNotBlank() }?.let(ContactPhotoLoader::getCached)
  }
  var loadedBitmap by remember(photoUri, photoVersion) { mutableStateOf<ImageBitmap?>(null) }
  if (cachedBitmap == null && !photoUri.isNullOrBlank()) {
    LaunchedEffect(photoUri, photoVersion) {
      loadedBitmap = ContactPhotoLoader.load(context, photoUri)
    }
  }
  Box(
    modifier = modifier
      .size(size)
      .clip(CircleShape)
      .background(MaterialTheme.colorScheme.secondaryContainer),
    contentAlignment = Alignment.Center,
  ) {
    val decoded = cachedBitmap ?: loadedBitmap
    if (decoded != null) {
      Image(
        bitmap = decoded,
        contentDescription = displayName,
        contentScale = ContentScale.Crop,
        modifier = Modifier.matchParentSize(),
      )
    } else {
      val (showPersonIcon, initial) = remember(displayName) {
        val trimmedName = displayName.trim()
        val isExplicitPlus = trimmedName == "+"
        val firstCodePoint = if (trimmedName.isNotEmpty()) trimmedName.codePointAt(0) else 0
        val person = trimmedName.isEmpty() || (!isExplicitPlus && !Character.isLetter(firstCodePoint))
        val init = if (person) "" else String(Character.toChars(Character.toUpperCase(firstCodePoint)))
        person to init
      }
      if (showPersonIcon) {
        Icon(
          painter = painterResource(R.drawable.ic_person),
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.size(size * 0.52f),
        )
      } else {
        Text(
          text = initial,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      }
    }
  }
}

@Composable
fun EnlargedContactPhotoBanner(
  displayName: String,
  photoUri: String?,
  modifier: Modifier = Modifier,
  shape: Shape = RoundedCornerShape(24.dp),
) {
  val context = LocalContext.current
  val photoVersion by ContactPhotoLoader.cacheVersionFlow.collectAsStateWithLifecycle()
  val cachedHighRes = remember(photoUri, photoVersion) {
    photoUri?.takeIf { it.isNotBlank() }?.let { uri ->
      ContactPhotoLoader.getCachedHighRes(uri) ?: ContactPhotoLoader.getCached(uri)
    }
  }
  var loadedBitmap by remember(photoUri, photoVersion) { mutableStateOf<ImageBitmap?>(null) }
  if (!photoUri.isNullOrBlank()) {
    LaunchedEffect(photoUri, photoVersion) {
      loadedBitmap = ContactPhotoLoader.loadHighRes(context, photoUri)
    }
  }
  val displayBitmap = loadedBitmap ?: cachedHighRes
  Surface(
    modifier = modifier.clip(shape),
    shape = shape,
    color = MaterialTheme.colorScheme.secondaryContainer,
  ) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      if (displayBitmap != null) {
        Image(
          bitmap = displayBitmap,
          contentDescription = displayName,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        Icon(
          painter = painterResource(R.drawable.ic_person),
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.size(64.dp),
        )
      }
    }
  }
}
