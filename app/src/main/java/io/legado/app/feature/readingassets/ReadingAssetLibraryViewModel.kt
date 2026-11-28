package io.legado.app.feature.readingassets

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.constant.AppLog
import io.legado.app.data.repository.AssetCloudEntry
import io.legado.app.data.repository.ReadingAssetInUseException
import io.legado.app.data.repository.ReadingAssetLibraryRepository
import io.legado.app.domain.model.ReadingAssetKind
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Stable
internal data class ReadingAssetRow(
    val id: String,
    val name: String,
    val size: Long = 0,
    val subtitle: String? = null,
    val directory: Boolean = false,
    val canDelete: Boolean = false,
)

@Stable
internal data class AssetCloudLocation(
    val containerId: String? = null,
    val containerName: String = "",
    val prefix: String = "",
)

internal enum class AssetLibraryNotice { Imported, PartialImport, LoadFailed, ImportFailed, DeleteFailed, InUse }
internal enum class AssetLibraryDialog { Preview, Delete }

@Stable
internal data class ReadingAssetLibraryState(
    val kind: ReadingAssetKind,
    val selecting: Boolean,
    val rows: ImmutableList<ReadingAssetRow> = persistentListOf(),
    val cloud: AssetCloudLocation? = null,
    val working: Boolean = true,
    val notice: AssetLibraryNotice? = null,
    val dialog: AssetLibraryDialog? = null,
    val dialogItem: ReadingAssetRow? = null,
    val selection: String? = null,
)

internal sealed interface ReadingAssetLibraryIntent {
    data object Refresh : ReadingAssetLibraryIntent
    data object OpenCloud : ReadingAssetLibraryIntent
    data object Up : ReadingAssetLibraryIntent
    data class ImportLocal(val uris: List<String>) : ReadingAssetLibraryIntent
    data class Open(val item: ReadingAssetRow) : ReadingAssetLibraryIntent
    data class Delete(val item: ReadingAssetRow) : ReadingAssetLibraryIntent
    data object ConfirmDelete : ReadingAssetLibraryIntent
    data object CloseDialog : ReadingAssetLibraryIntent
}

internal class ReadingAssetLibraryViewModel(
    kind: ReadingAssetKind,
    selecting: Boolean,
    private val repository: ReadingAssetLibraryRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ReadingAssetLibraryState(kind, selecting))
    val state = _state.asStateFlow()
    private var operation: Job? = null

    init {
        load(null)
    }

    fun onIntent(intent: ReadingAssetLibraryIntent) {
        when (intent) {
            ReadingAssetLibraryIntent.Refresh -> load(state.value.cloud)
            ReadingAssetLibraryIntent.OpenCloud -> load(AssetCloudLocation())
            ReadingAssetLibraryIntent.Up -> goUp()
            is ReadingAssetLibraryIntent.ImportLocal -> importLocal(intent.uris)
            is ReadingAssetLibraryIntent.Open -> open(intent.item)
            is ReadingAssetLibraryIntent.Delete -> _state.update {
                it.copy(dialog = AssetLibraryDialog.Delete, dialogItem = intent.item)
            }
            ReadingAssetLibraryIntent.ConfirmDelete -> delete()
            ReadingAssetLibraryIntent.CloseDialog -> clearDialog()
        }
    }

    private fun goUp() {
        val current = state.value.cloud ?: return
        val parent = when {
            current.containerId == null -> null
            current.prefix.isEmpty() -> AssetCloudLocation()
            else -> current.copy(prefix = current.prefix.trimEnd('/').substringBeforeLast('/', "")
                .let { if (it.isEmpty()) "" else "$it/" })
        }
        load(parent)
    }

    private fun load(cloud: AssetCloudLocation?) {
        val kind = state.value.kind
        _state.update { if (it.cloud == cloud) it else it.copy(cloud = cloud, rows = persistentListOf()) }
        runTask(AssetLibraryNotice.LoadFailed) {
            val rows = when {
                cloud == null -> repository.listLocal(kind).map {
                    ReadingAssetRow(it.path, it.name, it.size, canDelete = it.managed)
                }
                cloud.containerId == null -> repository.cloudContainers().map {
                    ReadingAssetRow(it.id, it.name, subtitle = it.path, directory = true)
                }
                else -> repository.listCloud(kind, cloud.containerId, cloud.prefix).map {
                    ReadingAssetRow(it.key, it.name, it.size, directory = it.isDirectory)
                }
            }
            _state.update { it.copy(rows = rows.toImmutableList()) }
        }
    }

    private fun open(item: ReadingAssetRow) {
        val current = state.value
        if (current.working) return
        val cloud = current.cloud
        when {
            cloud == null && current.selecting -> _state.update { it.copy(selection = item.id) }
            cloud == null -> _state.update { it.copy(dialog = AssetLibraryDialog.Preview, dialogItem = item) }
            cloud.containerId == null -> load(AssetCloudLocation(item.id, item.name))
            item.directory -> load(cloud.copy(prefix = item.id))
            else -> runTask(AssetLibraryNotice.ImportFailed) {
                val path = repository.importCloud(
                    current.kind, cloud.containerId, AssetCloudEntry(item.id, item.name, item.size, false),
                )
                _state.update {
                    it.copy(selection = path.takeIf { _ -> current.selecting }, notice = AssetLibraryNotice.Imported)
                }
            }
        }
    }

    private fun importLocal(uris: List<String>) {
        if (uris.isEmpty()) return
        val current = state.value
        runTask(AssetLibraryNotice.ImportFailed) {
            val paths = uris.mapNotNull { uri ->
                try {
                    repository.importLocal(current.kind, uri)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    AppLog.put("导入本地阅读素材失败", error)
                    null
                }
            }
            val rows = repository.listLocal(current.kind).map {
                ReadingAssetRow(it.path, it.name, it.size, canDelete = it.managed)
            }
            _state.update {
                it.copy(
                    rows = rows.toImmutableList(),
                    selection = paths.singleOrNull().takeIf { _ -> current.selecting },
                    notice = when (paths.size) {
                        0 -> AssetLibraryNotice.ImportFailed
                        uris.size -> AssetLibraryNotice.Imported
                        else -> AssetLibraryNotice.PartialImport
                    },
                )
            }
        }
    }

    private fun delete() {
        val current = state.value
        val item = current.dialogItem?.takeIf { current.dialog == AssetLibraryDialog.Delete && it.canDelete } ?: return
        clearDialog()
        runTask(AssetLibraryNotice.DeleteFailed) {
            repository.deleteLocal(current.kind, item.id)
            _state.update { it.copy(rows = it.rows.filterNot { row -> row.id == item.id }.toImmutableList()) }
        }
    }

    private fun clearDialog() = _state.update { it.copy(dialog = null, dialogItem = null) }

    private fun runTask(failure: AssetLibraryNotice, action: suspend () -> Unit) {
        operation?.cancel()
        _state.update { it.copy(working = true, notice = null) }
        operation = viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: ReadingAssetInUseException) {
                _state.update { it.copy(notice = AssetLibraryNotice.InUse) }
            } catch (error: Exception) {
                AppLog.put("读取或管理阅读素材失败", error)
                _state.update { it.copy(notice = failure) }
            } finally {
                if (isActive) _state.update { it.copy(working = false) }
            }
        }
    }
}
