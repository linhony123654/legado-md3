package io.legado.app.feature.storage

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import io.legado.app.R
import io.legado.app.data.repository.AppStorageArea
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.PrimaryButton
import io.legado.app.ui.widget.components.button.SecondaryButton
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.progressIndicator.AppLinearProgressIndicator
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import org.koin.androidx.compose.koinViewModel

@Composable
internal fun StorageManagementRouteScreen(
    onBack: () -> Unit,
    onOpenBookCache: () -> Unit,
    viewModel: StorageManagementViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.onIntent(StorageManagementIntent.SetBookFolder(it.toString())) }
    }
    StorageManagementScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onBack = onBack,
        onOpenBookCache = dropUnlessResumed(block = onOpenBookCache),
        onChooseDirectory = {
            picker.launch(state.usage?.bookFolderUri?.toUri()?.takeIf { it.scheme == "content" })
        },
    )
}

@Composable
private fun StorageManagementScreen(
    state: StorageManagementState,
    onIntent: (StorageManagementIntent) -> Unit,
    onBack: () -> Unit,
    onOpenBookCache: () -> Unit,
    onChooseDirectory: () -> Unit,
) {
    val context = LocalContext.current
    var cacheExpanded by rememberSaveable { mutableStateOf(false) }
    var dataExpanded by rememberSaveable { mutableStateOf(false) }
    AppScaffold(topBar = {
        GlassTopAppBar(
            title = stringResource(R.string.storage_management),
            navigationIcon = { TopBarNavigationButton(onClick = onBack) },
            actions = {
                TopBarActionButton(
                    onClick = { onIntent(StorageManagementIntent.Refresh) },
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.refresh),
                )
            },
        )
    }) { insets ->
        Box(
            modifier = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.working) AppText(stringResource(R.string.loading))
                state.message?.let { AppText(stringResource(it)) }
                state.usage?.let { usage ->
                    val userBytes = usage.totalBytes - usage.cacheBytes
                    NormalCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppText(stringResource(R.string.storage_current_usage))
                            AppText(Formatter.formatFileSize(context, usage.totalBytes), style = LegadoTheme.typography.headlineMedium)
                            AppLinearProgressIndicator(
                                progress = if (usage.totalBytes > 0) userBytes.toFloat() / usage.totalBytes else 0f,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            AppText(stringResource(
                                R.string.storage_usage_detail,
                                Formatter.formatFileSize(context, userBytes),
                                Formatter.formatFileSize(context, usage.cacheBytes),
                            ))
                            if (usage.incomplete) AppText(stringResource(R.string.storage_partial))
                        }
                    }
                    StorageSection(
                        title = stringResource(R.string.storage_cache),
                        size = Formatter.formatFileSize(context, usage.cacheBytes),
                        expanded = cacheExpanded,
                        onToggle = { cacheExpanded = !cacheExpanded },
                    ) {
                        AppStorageArea.entries.filter { it.isCache }.forEach { area ->
                            StorageAreaRow(
                                area = area,
                                size = Formatter.formatFileSize(context, usage.sizes.getValue(area)),
                                enabled = !state.working,
                                onManage = if (area == AppStorageArea.ReadingCache) onOpenBookCache else null,
                                onClear = if (area == AppStorageArea.NetworkCache) {
                                    { onIntent(StorageManagementIntent.RequestClear) }
                                } else null,
                            )
                        }
                    }
                    StorageSection(
                        title = stringResource(R.string.storage_user_data),
                        size = Formatter.formatFileSize(context, userBytes),
                        expanded = dataExpanded,
                        onToggle = { dataExpanded = !dataExpanded },
                    ) {
                        AppStorageArea.entries.filterNot { it.isCache }.forEach { area ->
                            StorageAreaRow(area, Formatter.formatFileSize(context, usage.sizes.getValue(area)))
                        }
                    }
                    NormalCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppText(stringResource(R.string.storage_directories), style = LegadoTheme.typography.titleMedium)
                            AppText(stringResource(R.string.storage_app_directory))
                            AppText(usage.appDirectory, style = LegadoTheme.typography.bodySmall)
                            AppText(stringResource(R.string.book_tree_uri_t))
                            AppText(
                                usage.bookFolder ?: stringResource(R.string.storage_folder_unset),
                                style = LegadoTheme.typography.bodySmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PrimaryButton(
                                    onClick = onChooseDirectory,
                                    enabled = !state.working,
                                    text = stringResource(R.string.storage_choose_folder),
                                )
                                SecondaryButton(
                                    onClick = { onIntent(StorageManagementIntent.SetBookFolder(null)) },
                                    enabled = !state.working,
                                    text = stringResource(R.string.restore_default),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (state.confirmClear) {
        AppAlertDialog(
            show = true,
            onDismissRequest = { onIntent(StorageManagementIntent.DismissClear) },
            title = stringResource(R.string.storage_network_cache),
            text = stringResource(R.string.storage_clear_network_confirm),
            confirmText = stringResource(R.string.clear),
            onConfirm = { onIntent(StorageManagementIntent.ClearNetwork) },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { onIntent(StorageManagementIntent.DismissClear) },
        )
    }
}

@Composable
private fun StorageSection(
    title: String,
    size: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val expansion = stringResource(if (expanded) R.string.a11y_expanded else R.string.a11y_collapsed)
    NormalCard(Modifier.fillMaxWidth()) {
        Column {
            ClickableSettingItem(
                title = title,
                description = size,
                modifier = Modifier.semantics { stateDescription = expansion },
                onClick = onToggle,
            )
            if (expanded) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun StorageAreaRow(
    area: AppStorageArea,
    size: String,
    enabled: Boolean = true,
    onManage: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null,
) {
    val label = when (area) {
        AppStorageArea.ReadingCache -> R.string.storage_reading_cache
        AppStorageArea.NetworkCache -> R.string.storage_network_cache
        AppStorageArea.TemporaryFiles -> R.string.storage_temporary_files
        AppStorageArea.Translations -> R.string.storage_translations
        AppStorageArea.LibraryAndFiles -> R.string.storage_books_and_files
        AppStorageArea.DatabaseAndSettings -> R.string.storage_database_settings
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            AppText(stringResource(label))
            AppText(size, style = LegadoTheme.typography.bodySmall)
        }
        if (onManage != null) SecondaryButton(onManage, enabled = enabled, text = stringResource(R.string.manage))
        if (onClear != null) SecondaryButton(onClear, enabled = enabled, text = stringResource(R.string.clear))
    }
}
