package com.babofon.app.feature.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.backup.BackupExportSummary
import com.babofon.app.data.backup.BackupRepository
import com.babofon.app.data.backup.BackupRestoreSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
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
)

@HiltViewModel
class BackupViewModel @Inject constructor(
  private val backupRepository: BackupRepository,
  private val permissionsManager: PermissionsManager,
) : ViewModel() {

  private val _uiState = MutableStateFlow(BackupUiState())
  val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

  init {
    refreshRoleStatus()
  }

  fun refreshRoleStatus() {
    viewModelScope.launch {
      val isSms = permissionsManager.snapshotAsync().isDefaultSms
      _uiState.update { it.copy(isDefaultSms = isSms) }
    }
  }

  fun smsRoleIntent(): Intent? = permissionsManager.createRoleIntent(PermissionsManager.ROLE_SMS)

  fun exportBackup(uri: Uri) {
    if (_uiState.value.isBusy) return
    _uiState.update {
      it.copy(isBusy = true, isExporting = true, errorMessage = null, exportSummary = null, restoreSummary = null)
    }
    viewModelScope.launch {
      try {
        val summary = withContext(NonCancellable) { backupRepository.exportToZip(uri) }
        _uiState.update { it.copy(isBusy = false, exportSummary = summary) }
      } catch (e: CancellationException) {
        throw e
      } catch (err: Exception) {
        _uiState.update { it.copy(isBusy = false, errorMessage = err.message.orEmpty()) }
      }
    }
  }

  fun restoreBackup(uri: Uri) {
    if (_uiState.value.isBusy) return
    _uiState.update {
      it.copy(isBusy = true, isExporting = false, errorMessage = null, exportSummary = null, restoreSummary = null)
    }
    viewModelScope.launch {
      try {
        val summary = withContext(NonCancellable) { backupRepository.restoreFromZip(uri) }
        _uiState.update { it.copy(isBusy = false, restoreSummary = summary) }
      } catch (e: CancellationException) {
        throw e
      } catch (err: Exception) {
        _uiState.update { it.copy(isBusy = false, errorMessage = err.message.orEmpty()) }
      }
    }
  }

  fun consumeLocaleRecreate() {
    _uiState.update { state ->
      val summary = state.restoreSummary ?: return@update state
      state.copy(restoreSummary = summary.copy(localeNeedsRecreate = false))
    }
  }
}
