package io.legado.app.feature.s3

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.data.repository.CloudStorageRepository
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.settings.CloudStorageSettings
import io.legado.app.domain.model.settings.S3Container
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

@Stable
internal data class S3ManageState(
    val containers: ImmutableList<S3Container> = persistentListOf(),
    val defaultId: String? = null,
    val cacheId: String? = null,
    val draft: S3ContainerDraft? = null,
    val pendingDelete: S3Container? = null,
    val isWorking: Boolean = false,
)

@Stable
internal data class S3ContainerDraft(
    val container: S3Container,
    val capacity: String,
    val error: String? = null,
) {
    constructor(container: S3Container) : this(
        container,
        if (container.capacityMb <= 0) "" else BigDecimal.valueOf(container.capacityMb)
            .divide(BigDecimal.valueOf(1024)).stripTrailingZeros().toPlainString(),
    )
}

internal sealed interface S3ManageIntent {
    data class OpenEditor(val id: String? = null) : S3ManageIntent
    data class Edit(val draft: S3ContainerDraft) : S3ManageIntent
    data object Save : S3ManageIntent
    data object Dismiss : S3ManageIntent
    data class Test(val id: String) : S3ManageIntent
    data class RefreshUsage(val id: String) : S3ManageIntent
    data class SetDefault(val id: String) : S3ManageIntent
    data class SetCache(val id: String?) : S3ManageIntent
    data class SetEnabled(val id: String, val enabled: Boolean) : S3ManageIntent
    data class AskToDelete(val id: String) : S3ManageIntent
    data object Delete : S3ManageIntent
}

internal data class S3ManageEffect(@StringRes val message: Int, val detail: String? = null)

internal class S3ContainerManageViewModel(
    private val settings: BackupSettingsGateway,
    private val storage: CloudStorageRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(S3ManageState())
    val state = _state.asStateFlow()

    private val _effects = MutableSharedFlow<S3ManageEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    init {
        viewModelScope.launch {
            settings.settings.collect { settings ->
                val cloud = settings.cloud
                _state.update {
                    it.copy(
                        containers = cloud.containers.toImmutableList(),
                        defaultId = cloud.defaultContainer?.id,
                        cacheId = cloud.cacheContainerId,
                    )
                }
            }
        }
    }

    fun onIntent(intent: S3ManageIntent) {
        if (_state.value.isWorking) return
        when (intent) {
            is S3ManageIntent.OpenEditor -> _state.update {
                val item = if (intent.id == null) S3Container()
                else it.containers.find { container -> container.id == intent.id } ?: return@update it
                it.copy(draft = S3ContainerDraft(item))
            }
            is S3ManageIntent.Edit -> _state.update { it.copy(draft = intent.draft.copy(error = null)) }
            S3ManageIntent.Save -> save()
            S3ManageIntent.Dismiss -> _state.update { it.copy(draft = null, pendingDelete = null) }
            is S3ManageIntent.Test -> withContainer(intent.id, R.string.s3_test_success) { storage.test(it) }
            is S3ManageIntent.RefreshUsage -> withContainer(intent.id, R.string.s3_capacity_refreshed) {
                storage.refreshUsage(it)
            }
            is S3ManageIntent.SetDefault -> updateContainer(intent.id) { _, current ->
                if (current.enabled) copy(defaultContainerId = current.id) else this
            }
            is S3ManageIntent.SetCache -> {
                if (intent.id == null) runAction {
                    settings.update { it.copy(cloud = it.cloud.copy(cacheContainerId = null)) }
                } else updateContainer(intent.id) { _, current ->
                    if (current.enabled) copy(cacheContainerId = current.id) else this
                }
            }
            is S3ManageIntent.SetEnabled -> updateContainer(intent.id) { list, current ->
                copy(
                    containers = list.map {
                        if (it.id == current.id) it.copy(enabled = intent.enabled) else it
                    },
                    defaultContainerId = defaultContainerId.takeUnless { !intent.enabled && it == current.id },
                    cacheContainerId = cacheContainerId.takeUnless { !intent.enabled && it == current.id },
                )
            }
            is S3ManageIntent.AskToDelete -> _state.update {
                it.copy(pendingDelete = it.containers.find { container -> container.id == intent.id })
            }
            S3ManageIntent.Delete -> {
                val target = _state.value.pendingDelete ?: return
                updateContainer(target.id) { list, _ ->
                    copy(
                        containers = list.filterNot { it.id == target.id },
                        defaultContainerId = defaultContainerId.takeUnless { it == target.id },
                        cacheContainerId = cacheContainerId.takeUnless { it == target.id },
                    )
                }
                _state.update { it.copy(pendingDelete = null) }
            }
        }
    }

    private fun save() {
        val draft = _state.value.draft ?: return
        val value = draft.container
        val edited = try {
            val capacity = draft.capacity.trim().replace(',', '.').ifEmpty { "0" }.toBigDecimal()
            require(capacity.signum() >= 0 && capacity <= MAX_CAPACITY_GB) { "Invalid capacity" }
            storage.validateContainer(
                value.copy(
                    id = value.id.ifBlank { UUID.randomUUID().toString() },
                    capacityMb = capacity.multiply(BigDecimal.valueOf(1024)).setScale(0, RoundingMode.CEILING).longValueExact(),
                    name = value.name.trim(),
                    prefix = value.prefix.trim().trim('/'),
                    accessKey = value.accessKey.trim(),
                    secretKey = value.secretKey.trim(),
                    sessionToken = value.sessionToken?.trim()?.ifEmpty { null },
                ),
            )
        } catch (error: IllegalArgumentException) {
            _state.update { it.copy(draft = draft.copy(error = error.localizedMessage ?: "Invalid S3 settings")) }
            return
        }
        runAction {
            settings.update { current ->
                val previous = current.cloud.containers.firstOrNull { it.id == edited.id }
                val sameLocation = previous?.endpoint == edited.endpoint && previous.bucket == edited.bucket &&
                    previous.prefix == edited.prefix && previous.pathStyle == edited.pathStyle
                val saved = edited.copy(
                    usedBytes = if (sameLocation) previous.usedBytes else 0,
                    lastRefreshTime = if (sameLocation) previous.lastRefreshTime else 0,
                )
                val cloud = current.cloud.copy(
                    containers = if (previous == null) current.cloud.containers + saved else
                        current.cloud.containers.map { if (it.id == saved.id) saved else it },
                    defaultContainerId = current.cloud.defaultContainerId.takeUnless { !saved.enabled && it == saved.id },
                    cacheContainerId = current.cloud.cacheContainerId.takeUnless { !saved.enabled && it == saved.id },
                )
                current.copy(cloud = cloud.copy(defaultContainerId = cloud.defaultContainer?.id))
            }
            _state.update { it.copy(draft = null) }
        }
    }

    private fun updateContainer(
        id: String,
        transform: CloudStorageSettings.(List<S3Container>, S3Container) -> CloudStorageSettings,
    ) {
        runAction {
            settings.update { settings ->
                val cloud = settings.cloud
                val current = cloud.containers.find { it.id == id } ?: return@update settings
                settings.copy(cloud = cloud.transform(cloud.containers, current))
            }
        }
    }

    private fun withContainer(id: String, @StringRes message: Int, action: suspend (S3Container) -> Unit) {
        val container = _state.value.containers.find { it.id == id } ?: return
        runAction {
            action(container)
            _effects.tryEmit(S3ManageEffect(message))
        }
    }

    private fun runAction(action: suspend () -> Unit) {
        _state.update { it.copy(isWorking = true) }
        viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _effects.tryEmit(S3ManageEffect(R.string.s3_action_failed, error.localizedMessage.orEmpty()))
            } finally {
                _state.update { it.copy(isWorking = false) }
            }
        }
    }

    private companion object {
        val MAX_CAPACITY_GB = BigDecimal.valueOf(Long.MAX_VALUE / 1024L / 1024L / 1024L)
    }
}
