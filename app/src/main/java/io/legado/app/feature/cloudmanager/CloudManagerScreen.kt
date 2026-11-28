package io.legado.app.feature.cloudmanager

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import io.legado.app.R
import io.legado.app.data.repository.CloudFileAction
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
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
internal fun CloudManagerRouteScreen(
    onBack: () -> Unit,
    viewModel: CloudManagerViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.onIntent(CloudManagerIntent.Upload(uri))
    }
    val leave = dropUnlessResumed(block = onBack)
    val up = { viewModel.onIntent(CloudManagerIntent.Up) }
    BackHandler(enabled = state.location != null, onBack = up)
    CloudManagerScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onBack = { if (state.location == null) leave() else up() },
        onChooseUpload = { replacement ->
            if (!state.working) {
                viewModel.onIntent(CloudManagerIntent.ChooseUpload(replacement))
                picker.launch(arrayOf("*/*"))
            }
        },
    )
}

@Composable
private fun CloudManagerScreen(
    state: CloudManagerState,
    onIntent: (CloudManagerIntent) -> Unit,
    onBack: () -> Unit,
    onChooseUpload: (CloudManagerRow?) -> Unit,
) {
    val context = LocalContext.current
    val location = state.location
    val title = when {
        location == null -> stringResource(R.string.cloud_manager_title)
        location.trash -> stringResource(R.string.cloud_manager_trash)
        location.folder.isNotEmpty() -> location.folder.substringAfterLast('/')
        else -> location.library.name
    }
    AppScaffold(topBar = {
        GlassTopAppBar(
            title = title,
            navigationIcon = { TopBarNavigationButton(onClick = onBack) },
            actions = {
                if (location == null && state.address != null) {
                    TopBarActionButton(
                        onClick = { onIntent(CloudManagerIntent.EditConnection) },
                        imageVector = Icons.Default.Settings,
                        contentDescription = stringResource(R.string.cloud_manager_connect),
                    )
                }
                if (location != null && !location.trash) {
                    TopBarActionButton(
                        onClick = { onIntent(CloudManagerIntent.OpenTrash) },
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = stringResource(R.string.cloud_manager_trash),
                    )
                    TopBarActionButton(
                        onClick = { onChooseUpload(null) },
                        imageVector = Icons.Default.CloudUpload,
                        contentDescription = stringResource(R.string.cloud_manager_upload),
                    )
                }
                if (state.address != null) {
                    TopBarActionButton(
                        onClick = { onIntent(CloudManagerIntent.Refresh) },
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.refresh),
                    )
                }
            },
        )
    }) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 820.dp).fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.working) item(key = "working") {
                    AppLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (!state.editingConnection) {
                    state.message?.let { message ->
                        item(key = "message") {
                            AppText(
                                stringResource(message),
                                color = if (state.failed) LegadoTheme.colorScheme.error
                                else LegadoTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                when {
                    state.address == null -> item(key = "connect") {
                        NormalCard(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AppText(stringResource(R.string.cloud_manager_connect_hint))
                                PrimaryButton(
                                    text = stringResource(R.string.cloud_manager_connect),
                                    onClick = { onIntent(CloudManagerIntent.EditConnection) },
                                )
                            }
                        }
                    }
                    location == null -> items(state.libraries, key = { "library:" + it.id }) { library ->
                        NormalCard(Modifier.fillMaxWidth()) {
                            ClickableSettingItem(
                                title = library.name,
                                imageVector = Icons.Default.Cloud,
                                onClick = { onIntent(CloudManagerIntent.OpenLibrary(library)) },
                            )
                        }
                    }
                    else -> {
                        if (location.trash || location.folder.isNotEmpty()) item(key = "path") {
                            AppText(
                                if (location.trash) location.library.name else location.library.name + " / " + location.folder,
                                color = LegadoTheme.colorScheme.onSurfaceVariant,
                                style = LegadoTheme.typography.bodySmall,
                            )
                        }
                        if (state.rows.isEmpty() && !state.working && !state.failed) item(key = "empty") {
                            AppText(stringResource(R.string.cloud_manager_empty))
                        }
                        items(state.rows, key = { "file:" + it.id }) { row ->
                            NormalCard(Modifier.fillMaxWidth()) {
                                ClickableSettingItem(
                                    title = if (location.trash) row.path else row.name,
                                    description = if (!row.directory) {
                                        val size = Formatter.formatFileSize(context, row.size)
                                        if (location.trash && row.modified > 0) {
                                            val date = DateUtils.formatDateTime(
                                                context, row.modified,
                                                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or
                                                    DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
                                            )
                                            "$size · $date"
                                        } else size
                                    } else null,
                                    imageVector = if (row.directory) Icons.Default.Folder else Icons.Default.Description,
                                    onClick = { onIntent(CloudManagerIntent.Open(row)) },
                                )
                            }
                        }
                        if (state.cursor != null) item(key = "more") {
                            SecondaryButton(
                                text = stringResource(R.string.load_more),
                                enabled = !state.working,
                                onClick = { onIntent(CloudManagerIntent.More) },
                            )
                        }
                    }
                }
            }
        }
    }
    if (state.editingConnection) ConnectionDialog(state, onIntent)
    if (state.dialog != null && state.selection != null) {
        FileDialog(state.selection, state.dialog, state.location?.trash == true, onIntent, onChooseUpload)
    }
}

@Composable
private fun ConnectionDialog(
    state: CloudManagerState,
    onIntent: (CloudManagerIntent) -> Unit,
) {
    var address by rememberSaveable { mutableStateOf(state.address.orEmpty()) }
    var token by remember { mutableStateOf("") }
    val dismiss = { onIntent(CloudManagerIntent.Dismiss) }
    AppAlertDialog(
        show = true,
        onDismissRequest = dismiss,
        title = stringResource(R.string.cloud_manager_connect),
        confirmText = stringResource(R.string.save),
        confirmEnabled = !state.working && address.isNotBlank() && (token.isNotBlank() || state.address != null),
        onConfirm = { onIntent(CloudManagerIntent.Connect(address, token)) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = dismiss,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppTextField(
                    value = address,
                    onValueChange = { address = it },
                    enabled = !state.working,
                    label = stringResource(R.string.cloud_manager_address),
                    placeholderText = "https://cloud.example.com",
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                AppTextField(
                    value = token,
                    onValueChange = { token = it },
                    enabled = !state.working,
                    label = stringResource(R.string.cloud_manager_token),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.working) AppLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                state.message?.let {
                    AppText(stringResource(it), color = LegadoTheme.colorScheme.error)
                }
                if (state.address != null) {
                    SecondaryButton(
                        text = stringResource(R.string.cloud_manager_disconnect),
                        enabled = !state.working,
                        onClick = { onIntent(CloudManagerIntent.Disconnect) },
                    )
                }
            }
        },
    )
}

@Composable
private fun FileDialog(
    row: CloudManagerRow,
    dialog: CloudManagerDialog,
    trash: Boolean,
    onIntent: (CloudManagerIntent) -> Unit,
    onChooseUpload: (CloudManagerRow?) -> Unit,
) {
    val dismiss = { onIntent(CloudManagerIntent.Dismiss) }
    when (dialog) {
        CloudManagerDialog.Actions -> AppAlertDialog(
            show = true,
            onDismissRequest = dismiss,
            title = row.name,
            confirmText = stringResource(R.string.close),
            onConfirm = dismiss,
            content = {
                Column {
                    AppText(row.path, color = LegadoTheme.colorScheme.onSurfaceVariant)
                    if (row.canImport) {
                        ClickableSettingItem(
                            title = stringResource(R.string.cloud_manager_import),
                            onClick = { onIntent(CloudManagerIntent.Import) },
                        )
                    }
                    if (row.etag != null) {
                        if (trash) {
                            ClickableSettingItem(
                                title = stringResource(R.string.cloud_manager_restore),
                                onClick = { onIntent(CloudManagerIntent.Mutate(CloudFileAction.Restore)) },
                            )
                            ClickableSettingItem(
                                title = stringResource(R.string.cloud_manager_purge),
                                onClick = { onIntent(CloudManagerIntent.ShowDialog(CloudManagerDialog.Purge)) },
                            )
                        } else {
                            ClickableSettingItem(
                                title = stringResource(R.string.cloud_manager_move),
                                onClick = { onIntent(CloudManagerIntent.ShowDialog(CloudManagerDialog.Move)) },
                            )
                            ClickableSettingItem(
                                title = stringResource(R.string.cloud_manager_replace),
                                onClick = { onIntent(CloudManagerIntent.ShowDialog(CloudManagerDialog.Replace)) },
                            )
                            ClickableSettingItem(
                                title = stringResource(R.string.cloud_manager_to_trash),
                                onClick = { onIntent(CloudManagerIntent.ShowDialog(CloudManagerDialog.Trash)) },
                            )
                        }
                    }
                }
            },
        )
        CloudManagerDialog.Move -> {
            var destination by rememberSaveable(row.id) { mutableStateOf(row.path) }
            AppAlertDialog(
                show = true,
                onDismissRequest = dismiss,
                title = stringResource(R.string.cloud_manager_move),
                confirmText = stringResource(R.string.save),
                confirmEnabled = destination.isNotBlank() && destination != row.path,
                onConfirm = { onIntent(CloudManagerIntent.Mutate(CloudFileAction.Move, destination)) },
                dismissText = stringResource(R.string.cancel),
                onDismiss = dismiss,
                content = {
                    AppTextField(
                        value = destination,
                        onValueChange = { destination = it },
                        label = stringResource(R.string.cloud_manager_destination),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
            )
        }
        CloudManagerDialog.Replace, CloudManagerDialog.Trash, CloudManagerDialog.Purge -> {
            val (action, message) = when (dialog) {
                CloudManagerDialog.Replace -> R.string.cloud_manager_replace to R.string.cloud_manager_replace_confirm
                CloudManagerDialog.Trash -> R.string.cloud_manager_to_trash to R.string.cloud_manager_trash_confirm
                else -> R.string.cloud_manager_purge to R.string.cloud_manager_purge_confirm
            }
            AppAlertDialog(
                show = true,
                onDismissRequest = dismiss,
                title = stringResource(action),
                text = stringResource(message, row.name),
                confirmText = stringResource(action),
                onConfirm = {
                    when (dialog) {
                        CloudManagerDialog.Replace -> onChooseUpload(row)
                        CloudManagerDialog.Trash -> onIntent(CloudManagerIntent.Mutate(CloudFileAction.Trash))
                        else -> onIntent(CloudManagerIntent.Mutate(CloudFileAction.Purge))
                    }
                },
                dismissText = stringResource(R.string.cancel),
                onDismiss = dismiss,
            )
        }
    }
}
