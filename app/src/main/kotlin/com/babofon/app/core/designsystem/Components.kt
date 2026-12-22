package com.babofon.app.core.designsystem

import android.content.Context
import android.net.Uri
import android.util.LruCache
import com.babofon.app.core.common.AppBitmapCompat
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.babofon.app.core.telecom.SimSlotInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.paging.LoadState
import com.babofon.app.R
import com.babofon.app.core.model.FavoriteContactUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi

val LongSetSaver: Saver<Set<Long>, LongArray> = Saver(
  save = { it.toLongArray() },
  restore = { it.toSet() },
)

fun LazyListScope.pagedRefreshStateItems(
  loadState: LoadState,
  itemCount: Int,
  @StringRes emptyTextRes: Int,
  keyPrefix: String,
) {
  if (itemCount > 0) return
  when (loadState) {
    is LoadState.Loading -> {
      item(key = "${keyPrefix}_loading", contentType = "loading") {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator()
        }
      }
    }
    is LoadState.Error -> {
      item(key = "${keyPrefix}_error", contentType = "error") {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = stringResource(R.string.error_generic_load),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
          )
        }
      }
    }
    is LoadState.NotLoading -> {
      item(key = "${keyPrefix}_empty", contentType = "empty") {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = stringResource(emptyTextRes),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
fun BabofonSearchTopBar(
  query: String,
  onQueryChange: (String) -> Unit,
  placeholder: String,
  onSettingsClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Surface(
      modifier = Modifier
        .weight(1f)
        .height(50.dp),
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_search),
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
          if (query.isEmpty()) {
            Text(
              text = placeholder,
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            textStyle = MaterialTheme.typography.bodyLarge.copy(
              color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier
              .fillMaxWidth()
              .semantics { contentDescription = placeholder },
          )
        }
        if (query.isNotEmpty()) {
          IconButton(
            onClick = { onQueryChange("") },
            modifier = Modifier.size(36.dp),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_close),
              contentDescription = stringResource(R.string.action_clear),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    FilledTonalIconButton(
      onClick = onSettingsClick,
      modifier = Modifier.size(48.dp),
    ) {
      Icon(
        painter = painterResource(R.drawable.ic_settings),
        contentDescription = stringResource(R.string.settings_title),
      )
    }
  }
}

object ContactPhotoLoader {
  private const val MAX_CACHE_BYTES = 20 * 1024 * 1024
  private const val MAX_HIGH_RES_CACHE_BYTES = 12 * 1024 * 1024
  private const val MAX_DECODE_DIM_PX = 96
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
    _cacheVersion.update { it + 1 }
  }

  fun clear() {
    cache.evictAll()
    highResCache.evictAll()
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
    val targetJob = raced ?: job
    targetJob.invokeOnCompletion {
      targetInFlight.remove(uriString, targetJob)
    }
    if (raced == null) {
      job.start()
    }
    return targetJob.await()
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

@Composable
fun QuickActionButtons(
  onCallClick: () -> Unit,
  onSmsClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  if (!enabled) return
  val containerColor = MaterialTheme.colorScheme.secondaryContainer
  val contentColor = MaterialTheme.colorScheme.onSecondaryContainer
  Row(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .size(38.dp)
        .clip(CircleShape)
        .background(containerColor)
        .clickable(onClick = onCallClick),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        painter = painterResource(R.drawable.ic_call),
        contentDescription = stringResource(R.string.action_call),
        tint = contentColor,
        modifier = Modifier.size(18.dp),
      )
    }
    Box(
      modifier = Modifier
        .size(38.dp)
        .clip(CircleShape)
        .background(containerColor)
        .clickable(onClick = onSmsClick),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        painter = painterResource(R.drawable.ic_chat_bubble_outline),
        contentDescription = stringResource(R.string.action_sms),
        tint = contentColor,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

@Composable
fun SimBadge(
  simSlot: Int,
  modifier: Modifier = Modifier,
) {
  val label = when (simSlot) {
    1 -> stringResource(R.string.sim_1)
    2 -> stringResource(R.string.sim_2)
    else -> stringResource(R.string.sim_slot_n, simSlot.coerceAtLeast(1))
  }
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(6.dp),
    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSecondaryContainer,
      maxLines = 1,
      softWrap = false,
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
    )
  }
}

@Composable
fun AutoFitNavLabel(
  text: String,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
    var fontSize by remember(text, maxWidth) { mutableStateOf(12.sp) }
    var letterSpacing by remember(text, maxWidth) { mutableStateOf(0.sp) }
    Text(
      text = text,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
      textAlign = TextAlign.Center,
      fontSize = fontSize,
      letterSpacing = letterSpacing,
      onTextLayout = { result ->
        if (result.didOverflowWidth && fontSize.value > 8.5f) {
          fontSize = (fontSize.value - 0.5f).coerceAtLeast(8.5f).sp
          letterSpacing = (-0.2).sp
        }
      },
    )
  }
}

@Composable
fun FavoritesStrip(
  favorites: List<FavoriteContactUi>,
  onFavoriteCall: (FavoriteContactUi) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (favorites.isEmpty()) return
  val listState = rememberLazyListState()
  val firstId = favorites.firstOrNull()?.id
  var prevFirstId by remember { mutableStateOf(firstId) }
  LaunchedEffect(firstId) {
    if (firstId != null && prevFirstId != firstId && listState.firstVisibleItemIndex <= 1) {
      listState.scrollToItem(0)
    }
    prevFirstId = firstId
  }

  Column(modifier = modifier.fillMaxWidth()) {
    Text(
      text = stringResource(R.string.favorites_title),
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    LazyRow(
      state = listState,
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(favorites, key = { it.id }) { contact ->
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
          modifier = Modifier
            .width(86.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable { onFavoriteCall(contact) },
        ) {
          Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Box {
              ContactAvatar(
                displayName = contact.displayName,
                photoUri = contact.photoUri,
                size = 46.dp,
              )
              if (contact.phoneNumber.isNotBlank()) {
                Box(
                  modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                  contentAlignment = Alignment.Center,
                ) {
                  Icon(
                    painter = painterResource(R.drawable.ic_call),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(11.dp),
                  )
                }
              }
            }
            Spacer(Modifier.height(6.dp))
            Text(
              text = contact.displayName,
              style = MaterialTheme.typography.labelMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
fun ActiveCallBanner(
  callerTitle: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    color = MaterialTheme.colorScheme.primaryContainer,
    modifier = modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .statusBarsPadding()
        .padding(horizontal = 16.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        painter = painterResource(R.drawable.ic_call),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.size(18.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = callerTitle,
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = stringResource(R.string.call_return_banner),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
        )
      }
    }
  }
}

@Composable
fun SimPickerDialog(
  sims: List<SimSlotInfo>,
  onSelect: (SimSlotInfo) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.call_choose_sim_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        sims.forEach { sim ->
          OutlinedButton(
            onClick = { onSelect(sim) },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.fillMaxWidth()) {
              val defaultLabel = stringResource(R.string.sim_slot_n, sim.slotNumber)
              val title = if (sim.displayName.isBlank() || sim.displayName.equals(defaultLabel, ignoreCase = true)) {
                defaultLabel
              } else {
                "$defaultLabel: ${sim.displayName}"
              }
              Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
              )
              if (sim.carrierName.isNotBlank() && sim.carrierName != sim.displayName) {
                Text(
                  text = sim.carrierName,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.contact_cancel))
      }
    },
  )
}

@Composable
fun SmsComposeWarningDialog(
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    icon = {
      Icon(
        painter = painterResource(R.drawable.ic_warning),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.size(28.dp),
      )
    },
    title = { Text(stringResource(R.string.sms_warning_title)) },
    text = { Text(stringResource(R.string.sms_warning_message)) },
    confirmButton = {
      TextButton(onClick = onConfirm) {
        Text(stringResource(R.string.sms_warning_continue))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.contact_cancel))
      }
    },
  )
}

@Composable
fun WhatsNewDialog(
  title: String,
  summary: String,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(summary, style = MaterialTheme.typography.bodyMedium) },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.whats_new_ok))
      }
    },
  )
}

