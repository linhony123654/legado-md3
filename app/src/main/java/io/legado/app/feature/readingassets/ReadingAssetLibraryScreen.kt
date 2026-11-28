package io.legado.app.feature.readingassets

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import coil3.compose.AsyncImage
import io.legado.app.R
import io.legado.app.domain.model.ReadingAssetKind
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.rememberCustomFont
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.SmallTonalButton
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.progressIndicator.AppLinearProgressIndicator
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun ReadingAssetLibraryRouteScreen(
    kind: ReadingAssetKind,
    selecting: Boolean,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
    viewModel: ReadingAssetLibraryViewModel = koinViewModel(parameters = { parametersOf(kind, selecting) }),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.onIntent(ReadingAssetLibraryIntent.ImportLocal(uris.map { it.toString() }))
    }
    LaunchedEffect(state.selection) {
        state.selection?.let(onSelect)
    }
    BackHandler(enabled = state.cloud != null) {
        viewModel.onIntent(ReadingAssetLibraryIntent.Up)
    }
    val leave = dropUnlessResumed(block = onBack)
    ReadingAssetLibraryScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onBack = { if (state.cloud == null) leave() else viewModel.onIntent(ReadingAssetLibraryIntent.Up) },
        onImport = { importPicker.launch(arrayOf(if (kind == ReadingAssetKind.Image) "image/*" else "*/*")) },
    )
}

@Composable
private fun ReadingAssetLibraryScreen(
    state: ReadingAssetLibraryState,
    onIntent: (ReadingAssetLibraryIntent) -> Unit,
    onBack: () -> Unit,
    onImport: () -> Unit,
) {
    val context = LocalContext.current
    val images = state.kind == ReadingAssetKind.Image
    val cloud = state.cloud
    val title = when {
        cloud != null -> stringResource(R.string.read_asset_s3)
        images -> stringResource(R.string.my_gallery)
        else -> stringResource(R.string.font_management)
    }
    AppScaffold(topBar = {
        GlassTopAppBar(
            title = title,
            navigationIcon = { TopBarNavigationButton(onClick = onBack) },
            actions = {
                if (cloud == null) {
                    TopBarActionButton(
                        onClick = { if (!state.working) onIntent(ReadingAssetLibraryIntent.OpenCloud) },
                        imageVector = Icons.Default.Cloud,
                        contentDescription = stringResource(R.string.read_asset_from_s3),
                    )
                    TopBarActionButton(
                        onClick = { if (!state.working) onImport() },
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.read_asset_import_device),
                    )
                }
                TopBarActionButton(
                    onClick = { if (!state.working) onIntent(ReadingAssetLibraryIntent.Refresh) },
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.refresh),
                )
            },
        )
    }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 860.dp).fillMaxSize()) {
                if (cloud?.containerId != null) {
                    AppText(
                        text = "${cloud.containerName} / ${cloud.prefix.trimEnd('/')}".trimEnd(),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.working) AppLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                state.notice?.let {
                    AppText(
                        text = stringResource(it.label),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.rows.isEmpty() && !state.working && state.notice == null) {
                    val empty = when {
                        cloud == null -> if (images) R.string.read_asset_empty_images else R.string.read_asset_empty_fonts
                        cloud.containerId == null -> R.string.read_asset_no_containers
                        else -> R.string.read_asset_cloud_empty
                    }
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        AppText(stringResource(empty), color = LegadoTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (cloud != null) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.rows, key = { it.id }) { item ->
                            ClickableSettingItem(
                                title = item.name,
                                description = item.subtitle?.takeIf(String::isNotBlank)
                                    ?: if (!item.directory) Formatter.formatFileSize(context, item.size) else null,
                                imageVector = when {
                                    item.directory -> Icons.Default.Folder
                                    images -> Icons.Default.Image
                                    else -> Icons.Default.TextFields
                                },
                                onClick = { onIntent(ReadingAssetLibraryIntent.Open(item)) },
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(if (images) 144.dp else 220.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.rows, key = { it.id }) { item ->
                            LocalAssetTile(
                                item = item,
                                image = images,
                                onOpen = { onIntent(ReadingAssetLibraryIntent.Open(item)) },
                                onDelete = {
                                    if (!state.working) onIntent(ReadingAssetLibraryIntent.Delete(item))
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    val item = state.dialogItem
    AppAlertDialog(
        show = state.dialog == AssetLibraryDialog.Delete && item != null,
        onDismissRequest = { onIntent(ReadingAssetLibraryIntent.CloseDialog) },
        title = stringResource(R.string.delete),
        text = item?.let { stringResource(R.string.read_asset_delete_confirm, it.name) },
        confirmText = stringResource(R.string.delete),
        onConfirm = { onIntent(ReadingAssetLibraryIntent.ConfirmDelete) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(ReadingAssetLibraryIntent.CloseDialog) },
    )
    AppAlertDialog(
        show = state.dialog == AssetLibraryDialog.Preview && item != null,
        onDismissRequest = { onIntent(ReadingAssetLibraryIntent.CloseDialog) },
        title = item?.name.orEmpty(),
        confirmText = stringResource(R.string.close),
        onConfirm = { onIntent(ReadingAssetLibraryIntent.CloseDialog) },
        content = {
            if (item != null) {
                if (images) {
                    AsyncImage(
                        model = item.id,
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 330.dp),
                    )
                } else {
                    val font = rememberCustomFont(item.id)
                    AppText(
                        text = stringResource(R.string.read_asset_font_sample),
                        style = LegadoTheme.typography.headlineSmall.copy(fontFamily = font),
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            }
        },
    )
}

@Composable
private fun LocalAssetTile(
    item: ReadingAssetRow,
    image: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    NormalCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Column {
            if (image) {
                AsyncImage(
                    model = item.id,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    AppText(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    AppText(
                        Formatter.formatFileSize(context, item.size),
                        style = LegadoTheme.typography.labelSmall,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.canDelete) {
                    SmallTonalButton(
                        onClick = onDelete,
                        icon = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.read_asset_delete_named, item.name),
                    )
                }
            }
        }
    }
}

private val AssetLibraryNotice.label: Int
    get() = when (this) {
        AssetLibraryNotice.Imported -> R.string.import_success
        AssetLibraryNotice.PartialImport -> R.string.read_asset_partial_import
        AssetLibraryNotice.LoadFailed -> R.string.read_asset_load_failed
        AssetLibraryNotice.ImportFailed -> R.string.read_asset_import_failed
        AssetLibraryNotice.DeleteFailed -> R.string.read_asset_delete_failed
        AssetLibraryNotice.InUse -> R.string.read_asset_in_use
    }
