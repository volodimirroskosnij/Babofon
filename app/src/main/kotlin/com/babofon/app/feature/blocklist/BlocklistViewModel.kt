package com.babofon.app.feature.blocklist

import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.blocklist.BlockedNumberItem
import com.babofon.app.data.blocklist.BlocklistRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class BlocklistUiState(
  val isChecking: Boolean = true,
  val canManage: Boolean = false,
  val items: List<BlockedNumberItem> = emptyList(),
)

@HiltViewModel
class BlocklistViewModel @Inject constructor(
  private val blocklistRepository: BlocklistRepository,
  private val permissionsManager: PermissionsManager,
) : ViewModel() {

  private val _canManage = MutableStateFlow<Boolean?>(null)
  private val _events = MutableSharedFlow<BlockActionResult>(extraBufferCapacity = 4)
  val events: SharedFlow<BlockActionResult> = _events.asSharedFlow()

  @OptIn(ExperimentalCoroutinesApi::class)
  val uiState: StateFlow<BlocklistUiState> = _canManage
    .flatMapLatest { canManage ->
      when (canManage) {
        null -> flowOf(BlocklistUiState(isChecking = true, canManage = false, items = emptyList()))
        true -> blocklistRepository.observeBlockedNumbers().map { items ->
          BlocklistUiState(isChecking = false, canManage = true, items = items)
        }
        false -> flowOf(BlocklistUiState(isChecking = false, canManage = false, items = emptyList()))
      }
    }
    .stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = BlocklistUiState(),
    )

  init {
    refreshCapability()
  }

  fun refreshCapability() {
    viewModelScope.launch {
      _canManage.value = blocklistRepository.canManageBlocklistAsync()
    }
  }

  fun dialerRoleIntent(): Intent = permissionsManager.createRoleOrSwitchIntent(PermissionsManager.ROLE_DIALER)

  fun addNumber(number: String) {
    if (number.isBlank()) return
    viewModelScope.launch {
      val res = blocklistRepository.blockNumbers(listOf(number))
      _events.tryEmit(res)
    }
  }

  fun unblock(item: BlockedNumberItem) {
    viewModelScope.launch {
      blocklistRepository.unblockById(item.id)
    }
  }
}
