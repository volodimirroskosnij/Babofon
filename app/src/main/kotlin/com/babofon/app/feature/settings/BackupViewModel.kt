package com.babofon.app.feature.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.backup.BackupExportSummary
import com.babofon.app.data.backup.BackupInvalidPasswordException
import com.babofon.app.data.backup.BackupPasswordRequiredException
import com.babofon.app.data.backup.BackupRepository
import com.babofon.app.data.backup.BackupRestoreSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@Immutable
data class BackupUiState(
  val isBusy: Boolean = false,
  val isExporting: Boolean = false,
  val isDefaultSms: Boolean = false,
  val exportSummary: BackupExportSummary? = null,
  val restoreSummary: BackupRestoreSummary? = null,
  val errorMessage: String? = null,
  val exportPasswordInterrupted: Boolean = false,
  val needsRestorePasswordUri: Uri? = null,
  val restorePasswordError: Boolean = false,
)

@HiltViewModel
class BackupViewModel @Inject constructor(
  @ApplicationContext private val context: Context,
  private val backupRepository: BackupRepository,
  private val permissionsManager: PermissionsManager,
) : ViewModel() {

  private val _uiState = MutableStateFlow(BackupUiState())
  val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

  // Held in ViewModel memory (never in SavedStateHandle/InstanceState) so rotation doesn't drop it.
  private var stagedExportPassword: CharArray? = null

  init {
    refreshRoleStatus()
  }

  fun refreshRoleStatus() {
    viewModelScope.launch {
      val isSms = permissionsManager.snapshotAsync().isDefaultSms
      _uiState.update { it.copy(isDefaultSms = isSms) }
    }
  }

  fun smsRoleIntent(): Intent = permissionsManager.createRoleOrSwitchIntent(PermissionsManager.ROLE_SMS)

  fun stageExportPassword(password: CharArray?) {
    stagedExportPassword?.fill('\u0000')
    stagedExportPassword = password?.copyOf()
  }

  fun clearStagedExportPassword() {
    stagedExportPassword?.fill('\u0000')
    stagedExportPassword = null
  }

  fun exportBackup(uri: Uri, requireEncryption: Boolean = false) {
    if (_uiState.value.isBusy) {
      clearStagedExportPassword()
      return
    }
    val passwordChars = stagedExportPassword
    stagedExportPassword = null

    if (requireEncryption && (passwordChars == null || passwordChars.isEmpty())) {
      passwordChars?.fill('\u0000')
      viewModelScope.launch(Dispatchers.IO) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
      }
      _uiState.update {
        it.copy(
          isBusy = false,
          exportSummary = null,
          restoreSummary = null,
          errorMessage = null,
          exportPasswordInterrupted = true,
        )
      }
      return
    }

    _uiState.update {
      it.copy(
        isBusy = true,
        isExporting = true,
        errorMessage = null,
        exportPasswordInterrupted = false,
        exportSummary = null,
        restoreSummary = null,
        needsRestorePasswordUri = null,
        restorePasswordError = false,
      )
    }
    viewModelScope.launch {
      try {
        val summary = withContext(NonCancellable) {
          backupRepository.exportToZip(uri, passwordChars)
        }
        _uiState.update { it.copy(isBusy = false, exportSummary = summary) }
      } catch (e: CancellationException) {
        throw e
      } catch (oom: OutOfMemoryError) {
        _uiState.update { it.copy(isBusy = false, errorMessage = oom.message ?: "Out of memory") }
      } catch (err: Exception) {
        _uiState.update { it.copy(isBusy = false, errorMessage = err.message.orEmpty()) }
      } finally {
        passwordChars?.fill('\u0000')
      }
    }
  }

  fun restoreBackup(uri: Uri, password: CharArray? = null) {
    if (_uiState.value.isBusy) {
      password?.fill('\u0000')
      return
    }
    _uiState.update {
      it.copy(
        isBusy = true,
        isExporting = false,
        errorMessage = null,
        exportPasswordInterrupted = false,
        exportSummary = null,
        restoreSummary = null,
        restorePasswordError = false,
      )
    }
    viewModelScope.launch {
      try {
        val summary = withContext(NonCancellable) {
          backupRepository.restoreFromZip(uri, password)
        }
        _uiState.update {
          it.copy(
            isBusy = false,
            restoreSummary = summary,
            needsRestorePasswordUri = null,
            restorePasswordError = false,
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: BackupPasswordRequiredException) {
        _uiState.update {
          it.copy(
            isBusy = false,
            needsRestorePasswordUri = uri,
            restorePasswordError = false,
          )
        }
      } catch (_: BackupInvalidPasswordException) {
        _uiState.update {
          it.copy(
            isBusy = false,
            needsRestorePasswordUri = uri,
            restorePasswordError = true,
          )
        }
      } catch (oom: OutOfMemoryError) {
        _uiState.update {
          it.copy(
            isBusy = false,
            needsRestorePasswordUri = null,
            errorMessage = oom.message ?: "Backup archive too large",
          )
        }
      } catch (err: Exception) {
        _uiState.update {
          it.copy(
            isBusy = false,
            needsRestorePasswordUri = null,
            errorMessage = err.message.orEmpty(),
          )
        }
      } finally {
        password?.fill('\u0000')
      }
    }
  }

  fun clearRestorePasswordError() {
    if (_uiState.value.restorePasswordError) {
      _uiState.update { it.copy(restorePasswordError = false) }
    }
  }

  fun dismissRestorePasswordPrompt() {
    if (_uiState.value.isBusy) return
    _uiState.update { it.copy(needsRestorePasswordUri = null, restorePasswordError = false) }
  }

  fun consumeLocaleRecreate() {
    _uiState.update { state ->
      val summary = state.restoreSummary ?: return@update state
      state.copy(restoreSummary = summary.copy(localeNeedsRecreate = false))
    }
  }

  override fun onCleared() {
    clearStagedExportPassword()
    super.onCleared()
  }
}
