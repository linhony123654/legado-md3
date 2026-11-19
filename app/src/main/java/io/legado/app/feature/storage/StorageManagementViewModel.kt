package io.legado.app.feature.storage

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.data.repository.AppStorageRepository
import io.legado.app.data.repository.AppStorageUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Stable
internal data class StorageManagementState(
    val usage: AppStorageUsage? = null,
    val working: Boolean = false,
    val confirmClear: Boolean = false,
    @StringRes val message: Int? = null,
)

internal sealed interface StorageManagementIntent {
    data object Refresh : StorageManagementIntent
    data object RequestClear : StorageManagementIntent
    data object DismissClear : StorageManagementIntent
    data object ClearNetwork : StorageManagementIntent
    data class SetBookFolder(val uri: String?) : StorageManagementIntent
}

internal class StorageManagementViewModel(private val repository: AppStorageRepository) : ViewModel() {
    private val _state = MutableStateFlow(StorageManagementState())
    val state = _state.asStateFlow()

    init {
        onIntent(StorageManagementIntent.Refresh)
    }

    fun onIntent(intent: StorageManagementIntent) {
        when (intent) {
            StorageManagementIntent.Refresh -> updateStorage(R.string.storage_read_error)
            StorageManagementIntent.RequestClear -> if (!_state.value.working) {
                _state.update { it.copy(confirmClear = true) }
            }
            StorageManagementIntent.DismissClear -> _state.update { it.copy(confirmClear = false) }
            StorageManagementIntent.ClearNetwork -> if (_state.value.confirmClear) {
                updateStorage(R.string.clear_cache_error, R.string.clear_cache_success) {
                    repository.clearNetworkCaches()
                }
            }
            is StorageManagementIntent.SetBookFolder -> updateStorage(R.string.storage_folder_error) {
                repository.setBookFolder(intent.uri)
            }
        }
    }

    private fun updateStorage(
        @StringRes failure: Int,
        @StringRes success: Int? = null,
        action: suspend () -> Unit = {},
    ) {
        if (_state.value.working) return
        _state.update { it.copy(working = true, confirmClear = false, message = null) }
        viewModelScope.launch {
            try {
                action()
                val usage = repository.inspect()
                _state.update { it.copy(usage = usage, message = success) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = failure) }
            } finally {
                _state.update { it.copy(working = false) }
            }
        }
    }
}
