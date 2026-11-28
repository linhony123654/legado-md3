package io.legado.app.feature.cloudmanager

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.data.repository.CloudFileAction
import io.legado.app.data.repository.CloudFileLibrary
import io.legado.app.data.repository.CloudManagerException
import io.legado.app.data.repository.CloudManagerRepository
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Stable
internal data class CloudManagerLibrary(val id: String, val name: String, val kind: String)

@Stable
internal data class CloudManagerLocation(
    val library: CloudManagerLibrary,
    val folder: String = "",
    val trash: Boolean = false,
)

@Stable
internal data class CloudManagerRow(
    val path: String,
    val size: Long,
    val modified: Long,
    val directory: Boolean,
    val etag: String?,
    val trashId: String?,
    val canImport: Boolean,
) {
    val name: String get() = path.substringAfterLast('/')
    val id: String get() = trashId ?: "$directory:$path"
}

internal enum class CloudManagerDialog { Actions, Move, Replace, Trash, Purge }

@Stable
internal data class CloudManagerState(
    val address: String?,
    val libraries: ImmutableList<CloudManagerLibrary> = persistentListOf(),
    val location: CloudManagerLocation? = null,
    val rows: ImmutableList<CloudManagerRow> = persistentListOf(),
    val cursor: String? = null,
    val working: Boolean = false,
    val editingConnection: Boolean = false,
    val selection: CloudManagerRow? = null,
    val dialog: CloudManagerDialog? = null,
    val message: Int? = null,
    val failed: Boolean = false,
)

internal sealed interface CloudManagerIntent {
    data object Refresh : CloudManagerIntent
    data object More : CloudManagerIntent
    data object Up : CloudManagerIntent
    data object OpenTrash : CloudManagerIntent
    data object EditConnection : CloudManagerIntent
    data object Dismiss : CloudManagerIntent
    data object Disconnect : CloudManagerIntent
    data class Connect(val address: String, val token: String) : CloudManagerIntent
    data class OpenLibrary(val library: CloudManagerLibrary) : CloudManagerIntent
    data class Open(val row: CloudManagerRow) : CloudManagerIntent
    data class ShowDialog(val dialog: CloudManagerDialog) : CloudManagerIntent
    data class Mutate(val action: CloudFileAction, val destination: String? = null) : CloudManagerIntent
    data object Import : CloudManagerIntent
    data class ChooseUpload(val replacement: CloudManagerRow?) : CloudManagerIntent
    data class Upload(val uri: Uri?) : CloudManagerIntent
}

internal class CloudManagerViewModel(
    private val repository: CloudManagerRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val _state = MutableStateFlow(CloudManagerState(address = repository.address))
    val state = _state.asStateFlow()
    private var upload: PendingUpload? = null

    init {
        if (_state.value.address != null) onIntent(CloudManagerIntent.Refresh)
    }

    fun onIntent(intent: CloudManagerIntent) {
        val current = state.value
        if (current.working) return
        when (intent) {
            CloudManagerIntent.Refresh -> runTask {
                if (current.location == null) showLibraries(repository.libraries()) else load(current.location)
            }
            CloudManagerIntent.More -> if (current.cursor != null && current.location != null) {
                runTask { load(current.location, current.cursor) }
            }
            CloudManagerIntent.Up -> up(current.location)
            CloudManagerIntent.OpenTrash -> current.location?.let { openLocation(it.copy(trash = true)) }
            CloudManagerIntent.EditConnection -> _state.update { it.copy(editingConnection = true, message = null) }
            CloudManagerIntent.Dismiss -> _state.update {
                it.copy(editingConnection = false, selection = null, dialog = null)
            }
            CloudManagerIntent.Disconnect -> runTask {
                repository.disconnect()
                _state.value = CloudManagerState(address = null)
            }
            is CloudManagerIntent.Connect -> runTask {
                showLibraries(repository.connect(intent.address, intent.token))
            }
            is CloudManagerIntent.OpenLibrary -> openLocation(CloudManagerLocation(intent.library))
            is CloudManagerIntent.Open -> {
                val location = current.location ?: return
                if (intent.row.directory) openLocation(location.copy(folder = intent.row.path))
                else _state.update { it.copy(selection = intent.row, dialog = CloudManagerDialog.Actions) }
            }
            is CloudManagerIntent.ShowDialog -> _state.update { it.copy(dialog = intent.dialog) }
            is CloudManagerIntent.Mutate -> mutate(current, intent)
            CloudManagerIntent.Import -> import(current)
            is CloudManagerIntent.ChooseUpload -> {
                val location = current.location?.takeUnless { it.trash } ?: return
                upload = PendingUpload(location, intent.replacement)
                savedStateHandle[KEY_UPLOAD_LIB_ID] = location.library.id
                savedStateHandle[KEY_UPLOAD_LIB_NAME] = location.library.name
                savedStateHandle[KEY_UPLOAD_LIB_KIND] = location.library.kind
                savedStateHandle[KEY_UPLOAD_FOLDER] = location.folder
                savedStateHandle[KEY_UPLOAD_REPLACE_PATH] = intent.replacement?.path
                savedStateHandle[KEY_UPLOAD_REPLACE_ETAG] = intent.replacement?.etag
                _state.update { it.copy(dialog = null, selection = null) }
            }
            is CloudManagerIntent.Upload -> {
                val pending = upload ?: restorePendingUpload()
                upload = null
                clearPendingUploadState()
                if (pending != null && intent.uri != null &&
                    (current.location == null || pending.location == current.location)
                ) {
                    runTask {
                        repository.upload(
                            pending.location.library.id, pending.location.folder, intent.uri,
                            pending.replacement?.path, pending.replacement?.etag,
                        )
                        refreshAfterWrite(pending.location)
                    }
                }
            }
        }
    }

    private fun showLibraries(libraries: List<CloudFileLibrary>) {
        _state.update {
            it.copy(
                address = repository.address, editingConnection = false, location = null,
                rows = persistentListOf(), cursor = null,
                libraries = libraries.map { lib -> CloudManagerLibrary(lib.id, lib.name, lib.kind) }.toImmutableList(),
            )
        }
    }

    private fun up(location: CloudManagerLocation?) {
        when {
            location == null -> Unit
            location.trash -> openLocation(location.copy(trash = false))
            location.folder.isNotEmpty() -> openLocation(location.copy(folder = location.folder.substringBeforeLast('/', "")))
            else -> _state.update { it.copy(location = null, rows = persistentListOf(), cursor = null, message = null) }
        }
    }

    private fun openLocation(location: CloudManagerLocation) {
        _state.update { it.copy(location = location, rows = persistentListOf(), cursor = null, selection = null, dialog = null) }
        runTask { load(location) }
    }

    private suspend fun load(location: CloudManagerLocation, cursor: String? = null) {
        val result = repository.list(location.library.id, location.folder, location.trash, cursor)
        val rows = result.entries.map { item ->
            CloudManagerRow(
                item.path, item.size, item.modified, item.directory, item.etag, item.trashId,
                !item.directory && !location.trash &&
                    repository.canImport(location.library.kind, item.path.substringAfterLast('/')),
            )
        }
        _state.update { state ->
            val all = if (cursor == null) rows else state.rows + rows
            val order = if (location.trash) compareByDescending<CloudManagerRow> { it.modified }
            else compareByDescending<CloudManagerRow> { it.directory }
            state.copy(
                rows = all.distinctBy(CloudManagerRow::id)
                    .sortedWith(order.thenBy { it.path.lowercase() })
                    .toImmutableList(),
                cursor = result.cursor,
            )
        }
    }

    private fun mutate(current: CloudManagerState, intent: CloudManagerIntent.Mutate) {
        val row = current.selection ?: return
        val location = current.location ?: return
        val etag = row.etag ?: return
        _state.update { it.copy(selection = null, dialog = null) }
        runTask {
            repository.mutate(location.library.id, intent.action, row.path, etag, row.trashId, intent.destination)
            refreshAfterWrite(location)
        }
    }

    private fun import(current: CloudManagerState) {
        val row = current.selection?.takeIf { it.canImport } ?: return
        val library = current.location?.library ?: return
        _state.update { it.copy(selection = null, dialog = null) }
        runTask {
            repository.importFile(CloudFileLibrary(library.id, library.name, library.kind), row.path)
            _state.update { it.copy(message = R.string.cloud_manager_imported) }
        }
    }

    private suspend fun refreshAfterWrite(location: CloudManagerLocation) {
        try {
            load(location)
            _state.update { it.copy(message = R.string.success) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            _state.update {
                it.copy(
                    rows = persistentListOf(), cursor = null,
                    message = R.string.cloud_manager_refresh_failed, failed = true,
                )
            }
        }
    }

    private fun runTask(action: suspend () -> Unit) {
        _state.update { it.copy(working = true, message = null, failed = false) }
        viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(message = errorMessage(error), failed = true) }
            } finally {
                _state.update { it.copy(working = false) }
            }
        }
    }

    private fun errorMessage(error: Exception): Int = when ((error as? CloudManagerException)?.reason) {
        "unauthorized" -> R.string.cloud_manager_unauthorized
        "invalid_address" -> R.string.cloud_manager_invalid_address
        "invalid_path" -> R.string.cloud_manager_invalid_path
        "destination_exists" -> R.string.cloud_manager_exists
        "object_changed", "condition_required", "not_found" -> R.string.cloud_manager_changed
        "copy_kept" -> R.string.cloud_manager_copy_kept
        "file_too_large", "copy_too_large" -> R.string.cloud_manager_file_too_large
        else -> R.string.cloud_manager_failed
    }

    private fun restorePendingUpload(): PendingUpload? {
        val libId = savedStateHandle.get<String>(KEY_UPLOAD_LIB_ID) ?: return null
        val libName = savedStateHandle.get<String>(KEY_UPLOAD_LIB_NAME) ?: return null
        val libKind = savedStateHandle.get<String>(KEY_UPLOAD_LIB_KIND) ?: return null
        val folder = savedStateHandle.get<String>(KEY_UPLOAD_FOLDER).orEmpty()
        val replacePath = savedStateHandle.get<String>(KEY_UPLOAD_REPLACE_PATH)
        val replaceEtag = savedStateHandle.get<String>(KEY_UPLOAD_REPLACE_ETAG)
        val replacement = replacePath?.let {
            CloudManagerRow(it, 0L, 0L, directory = false, etag = replaceEtag, trashId = null, canImport = false)
        }
        return PendingUpload(CloudManagerLocation(CloudManagerLibrary(libId, libName, libKind), folder), replacement)
    }

    private fun clearPendingUploadState() {
        savedStateHandle.remove<String>(KEY_UPLOAD_LIB_ID)
        savedStateHandle.remove<String>(KEY_UPLOAD_LIB_NAME)
        savedStateHandle.remove<String>(KEY_UPLOAD_LIB_KIND)
        savedStateHandle.remove<String>(KEY_UPLOAD_FOLDER)
        savedStateHandle.remove<String>(KEY_UPLOAD_REPLACE_PATH)
        savedStateHandle.remove<String>(KEY_UPLOAD_REPLACE_ETAG)
    }

    private data class PendingUpload(val location: CloudManagerLocation, val replacement: CloudManagerRow?)

    private companion object {
        const val KEY_UPLOAD_LIB_ID = "pending_upload_lib_id"
        const val KEY_UPLOAD_LIB_NAME = "pending_upload_lib_name"
        const val KEY_UPLOAD_LIB_KIND = "pending_upload_lib_kind"
        const val KEY_UPLOAD_FOLDER = "pending_upload_folder"
        const val KEY_UPLOAD_REPLACE_PATH = "pending_upload_replace_path"
        const val KEY_UPLOAD_REPLACE_ETAG = "pending_upload_replace_etag"
    }
}
