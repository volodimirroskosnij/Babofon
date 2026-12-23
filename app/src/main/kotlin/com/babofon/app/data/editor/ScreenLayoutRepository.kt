package com.babofon.app.data.editor

import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.di.ApplicationScope
import com.babofon.app.core.di.IoDispatcher
import com.babofon.app.data.local.ScreenLayoutDao
import com.babofon.app.data.local.ScreenLayoutEntity
import com.babofon.app.ui.editor.EditableScreenId
import com.babofon.app.ui.editor.IncomingCallLayoutConfig
import com.babofon.app.ui.editor.InterfaceLayoutCodec
import com.babofon.app.ui.editor.ScreenLayoutsConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScreenLayoutRepository @Inject constructor(
  private val screenLayoutDao: ScreenLayoutDao,
  private val appPreferences: AppPreferences,
  @ApplicationScope private val appScope: CoroutineScope,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
  private val migrationMutex = Mutex()
  @Volatile
  private var migrated: Boolean = false

  val incomingCallLayout: Flow<IncomingCallLayoutConfig> =
    screenLayoutDao.observeById(EditableScreenId.INCOMING_CALL.id)
      .map { entity ->
        if (entity == null) {
          IncomingCallLayoutConfig.Default
        } else {
          InterfaceLayoutCodec.decodeIncomingCall(entity.configJson)
        }
      }
      .distinctUntilChanged()

  private val _incomingCallLayoutState = MutableStateFlow<IncomingCallLayoutConfig?>(null)
  /** Eagerly cached layout (`null` only until the first Room read completes after migration). */
  val incomingCallLayoutState: StateFlow<IncomingCallLayoutConfig?> = _incomingCallLayoutState.asStateFlow()

  init {
    appScope.launch(ioDispatcher) {
      ensureMigrated()
      incomingCallLayout.collect { layout ->
        _incomingCallLayoutState.value = layout
      }
    }
  }

  suspend fun getIncomingCallLayout(): IncomingCallLayoutConfig = withContext(ioDispatcher) {
    ensureMigrated()
    val entity = screenLayoutDao.getById(EditableScreenId.INCOMING_CALL.id)
    if (entity == null) {
      IncomingCallLayoutConfig.Default
    } else {
      InterfaceLayoutCodec.decodeIncomingCall(entity.configJson)
    }
  }

  suspend fun saveIncomingCallLayout(layout: IncomingCallLayoutConfig) = withContext(ioDispatcher) {
    ensureMigrated()
    upsertIncomingCallLayoutLocked(layout)
  }

  suspend fun exportAllAsJson(): String = withContext(ioDispatcher) {
    val config = ScreenLayoutsConfig(
      incomingCall = getIncomingCallLayout(),
    )
    InterfaceLayoutCodec.encode(config)
  }

  suspend fun importFromJson(raw: String?) = withContext(ioDispatcher) {
    ensureMigrated()
    val decoded = InterfaceLayoutCodec.decodeOrNull(raw) ?: return@withContext
    upsertIncomingCallLayoutLocked(decoded.incomingCall)
  }

  private suspend fun upsertIncomingCallLayoutLocked(layout: IncomingCallLayoutConfig) {
    val clean = layout.sanitized()
    val encoded = InterfaceLayoutCodec.encodeIncomingCall(clean)
    screenLayoutDao.upsert(
      ScreenLayoutEntity(
        screenId = EditableScreenId.INCOMING_CALL.id,
        configJson = encoded,
        updatedAtMillis = System.currentTimeMillis(),
      ),
    )
    _incomingCallLayoutState.value = clean
  }

  private suspend fun ensureMigrated() {
    if (migrated) return
    migrationMutex.withLock {
      if (migrated) return
      val legacy = appPreferences.readLegacyScreenLayoutsJson()
      if (legacy != null) {
        val existing = screenLayoutDao.getById(EditableScreenId.INCOMING_CALL.id)
        if (existing == null) {
          val decoded = InterfaceLayoutCodec.decodeOrNull(legacy)
          if (decoded != null) {
            upsertIncomingCallLayoutLocked(decoded.incomingCall)
          }
        }
        appPreferences.clearLegacyScreenLayoutsJson()
      }
      migrated = true
    }
  }
}
