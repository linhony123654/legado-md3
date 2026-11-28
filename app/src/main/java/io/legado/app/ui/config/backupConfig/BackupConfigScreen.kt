package io.legado.app.ui.config.backupConfig

import io.legado.app.feature.settings.search.SearchableSetting
import io.legado.app.feature.settings.search.SearchableSettingsList
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import io.legado.app.R
import io.legado.app.domain.model.settings.CLOUD_SETUP_MAX_PASSWORD_LENGTH
import io.legado.app.domain.model.settings.CLOUD_SETUP_MIN_PASSWORD_LENGTH
import io.legado.app.domain.model.settings.CloudStorageType
import io.legado.app.help.storage.ImportOldData
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.SplicedColumnGroup
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.card.SelectionItemCard
import io.legado.app.ui.widget.components.checkBox.CheckboxItem
import io.legado.app.ui.widget.components.filePicker.FilePickerSheet
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.DropdownListSettingItem
import io.legado.app.ui.widget.components.settingItem.InputSettingItem
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.tabRow.CardTabRow
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.takePersistablePermissionSafely
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.collectLatest
import org.koin.androidx.compose.koinViewModel

@Composable
fun BackupConfigRouteScreen(
    onBackClick: () -> Unit,
    onManageS3: () -> Unit,
    onWebShelf: () -> Unit,
    viewModel: BackupConfigViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val state = viewModel.uiState.collectAsStateWithLifecycle().value
    val snackbarHostState = remember { SnackbarHostState() }
    val selectBackupPathLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        uri.takePersistablePermissionSafely(context)
        val path = if (uri.isContentScheme()) uri.toString() else uri.path.orEmpty()
        viewModel.onIntent(BackupConfigIntent.BackupDirectorySelected(path, runBackup = false))
    }
    val backupAndSelectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        uri.takePersistablePermissionSafely(context)
        val path = if (uri.isContentScheme()) uri.toString() else uri.path.orEmpty()
        viewModel.onIntent(BackupConfigIntent.BackupDirectorySelected(path, runBackup = true))
    }
    val restoreFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.onIntent(BackupConfigIntent.RestoreLocal(it.toString())) } }
    val importOldLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { ImportOldData.importUri(context, it) } }
    val importCloudSetupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.onIntent(BackupConfigIntent.CloudSetupImportSelected(it.toString())) } }
    val exportCloudSetupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> viewModel.onIntent(BackupConfigIntent.CloudSetupExportSelected(uri?.toString())) }

    LaunchedEffect(state.chooseCloudSetupDestination) {
        if (state.chooseCloudSetupDestination) {
            exportCloudSetupLauncher.launch("legado-cloud.legadosetup")
            viewModel.onIntent(BackupConfigIntent.CloudSetupExportPickerLaunched)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collectLatest { effect ->
            when (effect) {
                BackupConfigEffect.LaunchBackupDirectoryPicker -> selectBackupPathLauncher.launch(null)
                BackupConfigEffect.LaunchBackupAndRunDirectoryPicker ->
                    backupAndSelectLauncher.launch(null)
                BackupConfigEffect.LaunchRestoreFilePicker ->
                    restoreFileLauncher.launch(arrayOf("application/zip"))
                BackupConfigEffect.LaunchImportOldDataPicker -> importOldLauncher.launch(arrayOf("*/*"))
                BackupConfigEffect.LaunchCloudSetupImportPicker ->
                    importCloudSetupLauncher.launch(arrayOf("*/*"))
                is BackupConfigEffect.RequestStoragePermission -> {
                    PermissionsCompat.Builder()
                        .addPermissions(*Permissions.Group.STORAGE)
                        .rationale(R.string.tip_perm_request_storage)
                        .onGranted {
                            viewModel.onIntent(
                                BackupConfigIntent.PerformBackup(effect.path, effect.mode)
                            )
                        }
                        .request()
                }
                is BackupConfigEffect.ShowMessage -> {
                    val message = effect.argument?.let {
                        context.getString(effect.messageRes, it)
                    } ?: context.getString(effect.messageRes)
                    snackbarHostState.showSnackbar(message)
                }
            }
        }
    }

    BackupConfigScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onBackClick = onBackClick,
        snackbarHostState = snackbarHostState,
        onManageS3 = dropUnlessResumed(block = onManageS3),
        onWebShelf = dropUnlessResumed(block = onWebShelf),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupConfigScreen(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
    onBackClick: () -> Unit,
    snackbarHostState: SnackbarHostState,
    onManageS3: () -> Unit,
    onWebShelf: () -> Unit,
) {
    val settings = state.settings
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.backup_restore),
                scrollBehavior = scrollBehavior,
                navigationIcon = { TopBarNavigationButton(onClick = onBackClick) },
            )
        },
    ) { paddingValues ->
        SearchableSettingsList(
            modifier = Modifier.fillMaxSize(),
            contentPadding = adaptiveContentPadding(
                top = paddingValues.calculateTopPadding(),
                bottom = 120.dp,
            ),
        ) {
            item {
                SplicedColumnGroup(title = stringResource(R.string.cloud_setup_group)) {
                    SearchableSetting("backup.cloud_setup_import") {
                        ClickableSettingItem(
                            title = stringResource(R.string.cloud_setup_import),
                            description = stringResource(R.string.cloud_setup_import_summary),
                            onClick = dropUnlessResumed { onIntent(BackupConfigIntent.RequestCloudSetupImport) },
                        )
                    }
                    SearchableSetting("backup.cloud_setup_export") {
                        ClickableSettingItem(
                            title = stringResource(R.string.cloud_setup_export),
                            description = stringResource(R.string.cloud_setup_export_summary),
                            onClick = { onIntent(BackupConfigIntent.RequestCloudSetupExport) },
                        )
                    }
                }
                SplicedColumnGroup(title = stringResource(R.string.cloud_storage)) {
                    ClickableSettingItem(
                        title = stringResource(R.string.web_shelf_title),
                        description = stringResource(R.string.web_shelf_summary),
                        onClick = onWebShelf,
                    )
                    SearchableSetting("backup.cloud_storage_type") {
                        DropdownListSettingItem(
                            title = stringResource(R.string.cloud_storage_type),
                            selectedValue = settings.cloud.type.name,
                            displayEntries = arrayOf("WebDAV", stringResource(R.string.s3_storage)),
                            entryValues = arrayOf(CloudStorageType.WEBDAV.name, CloudStorageType.S3.name),
                            onValueChange = {
                                onIntent(BackupConfigIntent.SetCloudStorageType(CloudStorageType.fromStoredValue(it)))
                            },
                        )
                    }
                    if (settings.cloud.type == CloudStorageType.WEBDAV) {
                        SearchableSetting("backup.web_dav_url") {
                            InputSettingItem(
                                title = stringResource(R.string.web_dav_url),
                                description = stringResource(R.string.web_dav_url_s),
                                value = settings.webDavUrl,
                                defaultValue = "",
                                onConfirm = { onIntent(BackupConfigIntent.SetWebDavUrl(it)) },
                            )
                        }
                        SearchableSetting("backup.web_dav_account") {
                            ClickableSettingItem(
                                title = stringResource(R.string.web_dav_account),
                                description = stringResource(R.string.web_dav_account_d),
                                onClick = { onIntent(BackupConfigIntent.OpenWebDavAuth) },
                            )
                        }
                        SearchableSetting("backup.sub_dir") {
                            InputSettingItem(
                                title = stringResource(R.string.sub_dir),
                                value = settings.webDavDir,
                                defaultValue = "legado",
                                onConfirm = { onIntent(BackupConfigIntent.SetWebDavDir(it)) },
                            )
                        }
                        SearchableSetting("backup.test_sync_t") {
                            ClickableSettingItem(
                                title = stringResource(R.string.test_sync_t),
                                description = stringResource(R.string.test_sync_d),
                                onClick = { onIntent(BackupConfigIntent.TestWebDav) },
                            )
                        }
                        SwitchSettingItem(
                            title = stringResource(R.string.webdav_weak_etag_compat),
                            description = stringResource(R.string.webdav_weak_etag_compat_summary),
                            checked = settings.cloud.allowWeakWebDavEtag,
                            onCheckedChange = { onIntent(BackupConfigIntent.SetAllowWeakWebDavEtag(it)) },
                        )
                    } else {
                        ClickableSettingItem(
                            title = stringResource(R.string.s3_container_manage),
                            description = stringResource(R.string.s3_container_manage_summary),
                            onClick = onManageS3,
                        )
                        ClickableSettingItem(
                            title = stringResource(R.string.s3_cache_container),
                            description = settings.cloud.cacheContainer?.let { it.name.ifBlank { it.bucket } }
                                ?: stringResource(R.string.s3_no_container),
                            onClick = onManageS3,
                        )
                        SwitchSettingItem(
                            title = stringResource(R.string.s3_auto_switch),
                            description = stringResource(R.string.s3_auto_switch_summary),
                            checked = settings.cloud.autoSwitch,
                            onCheckedChange = { onIntent(BackupConfigIntent.SetS3AutoSwitch(it)) },
                        )
                    }
                    SearchableSetting("backup.sync_book_progress_t") {
                        SwitchSettingItem(
                            title = stringResource(R.string.sync_book_progress_t),
                            description = stringResource(R.string.sync_book_progress_s),
                            checked = settings.syncBookProgress,
                            onCheckedChange = { onIntent(BackupConfigIntent.SetSyncBookProgress(it)) },
                        )
                    }
                    if (settings.syncBookProgress) {
                        SearchableSetting("backup.sync_book_progress_plus_t") {
                            SwitchSettingItem(
                                title = stringResource(R.string.sync_book_progress_plus_t),
                                description = stringResource(R.string.sync_book_progress_plus_s),
                                checked = settings.syncBookProgressPlus,
                                onCheckedChange = {
                                    onIntent(BackupConfigIntent.SetSyncBookProgressPlus(it))
                                },
                            )
                        }
                    }
                    SearchableSetting("backup.webdav_device_name") {
                        InputSettingItem(
                            title = stringResource(R.string.cloud_device_name),
                            value = settings.webDavDeviceName,
                            defaultValue = "",
                            onConfirm = { onIntent(BackupConfigIntent.SetWebDavDeviceName(it)) },
                        )
                    }
                    SearchableSetting("backup.auto_check_new_backup_t") {
                        SwitchSettingItem(
                            title = stringResource(R.string.auto_check_new_backup_t),
                            description = stringResource(R.string.auto_check_new_backup_s),
                            checked = settings.autoCheckNewBackup,
                            onCheckedChange = {
                                onIntent(BackupConfigIntent.SetAutoCheckNewBackup(it))
                            },
                        )
                    }
                    SearchableSetting("backup.backup_sync_mode") {
                        DropdownListSettingItem(
                            title = stringResource(R.string.backup_sync_mode),
                            description = stringResource(R.string.backup_sync_mode_summary),
                            selectedValue = settings.backupSyncMode,
                            displayEntries = stringArrayResource(R.array.backup_sync_mode),
                            entryValues = stringArrayResource(R.array.backup_sync_mode_value),
                            onValueChange = { onIntent(BackupConfigIntent.SetBackupSyncMode(it)) },
                        )
                    }
                }
                SplicedColumnGroup(title = stringResource(R.string.backup_restore)) {
                    SearchableSetting("backup.backup_path") {
                        ClickableSettingItem(
                            title = stringResource(R.string.backup_path),
                            description = settings.backupPath ?: stringResource(R.string.select_backup_path),
                            onClick = {
                                onIntent(BackupConfigIntent.OpenSheet(BackupConfigSheet.ChooseBackupPath))
                            },
                        )
                    }
                    SearchableSetting("backup.backup") {
                        ClickableSettingItem(
                            title = stringResource(R.string.backup),
                            description = stringResource(R.string.cloud_backup_summary),
                            onClick = {
                                onIntent(BackupConfigIntent.OpenSheet(BackupConfigSheet.BackupOptions))
                            },
                        )
                    }
                    SearchableSetting("backup.restore") {
                        ClickableSettingItem(
                            title = stringResource(R.string.restore),
                            description = stringResource(R.string.restore_summary),
                            onClick = {
                                onIntent(BackupConfigIntent.OpenSheet(BackupConfigSheet.RestoreOptions))
                            },
                        )
                    }
                    SearchableSetting("backup.restore_ignore") {
                        ClickableSettingItem(
                            title = stringResource(R.string.restore_ignore),
                            description = stringResource(R.string.restore_ignore_summary),
                            onClick = { onIntent(BackupConfigIntent.OpenIgnoreDialog) },
                        )
                    }
                    SearchableSetting("backup.backup_ignore") {
                        ClickableSettingItem(
                            title = stringResource(R.string.backup_ignore),
                            description = stringResource(R.string.backup_ignore_summary),
                            onClick = { onIntent(BackupConfigIntent.OpenBackupIgnoreDialog) },
                        )
                    }
                    SearchableSetting("backup.menu_import_old_version") {
                        ClickableSettingItem(
                            title = stringResource(R.string.menu_import_old_version),
                            description = stringResource(R.string.import_old_summary),
                            onClick = { onIntent(BackupConfigIntent.RequestImportOldData) },
                        )
                    }
                    SearchableSetting("backup.only_latest_backup_t") {
                        SwitchSettingItem(
                            title = stringResource(R.string.only_latest_backup_t),
                            description = stringResource(R.string.only_latest_backup_s),
                            checked = settings.onlyLatestBackup,
                            onCheckedChange = { onIntent(BackupConfigIntent.SetOnlyLatestBackup(it)) },
                        )
                    }
                }
            }
        }
    }

    BackupConfigSheets(state, onIntent)
    BackupConfigDialogs(state, onIntent)
}

@Composable
private fun BackupConfigSheets(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    FilePickerSheet(
        show = state.activeSheet == BackupConfigSheet.ChooseBackupPath,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        onSelectSysDir = { onIntent(BackupConfigIntent.SelectBackupDirectory) },
    )
    FilePickerSheet(
        show = state.activeSheet == BackupConfigSheet.ChooseBackupAndRun,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        onSelectSysDir = { onIntent(BackupConfigIntent.SelectBackupAndRunDirectory) },
    )
    BackupOptionSheet(
        show = state.activeSheet == BackupConfigSheet.BackupOptions,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        onBackupToLocal = { onIntent(BackupConfigIntent.RequestBackup("local")) },
        onBackupToNetwork = { onIntent(BackupConfigIntent.RequestBackup("webdav")) },
        onBackupToLocalAndNetwork = { onIntent(BackupConfigIntent.RequestBackup("both")) },
    )
    RestoreOptionSheet(
        show = state.activeSheet == BackupConfigSheet.RestoreOptions,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        onRestoreFromLocal = { onIntent(BackupConfigIntent.RequestLocalRestore) },
        onRestoreFromNetwork = { onIntent(BackupConfigIntent.RequestNetworkRestore) },
    )
    AppModalBottomSheet(
        show = state.activeSheet == BackupConfigSheet.RestoreFiles && state.cloudBackups.isNotEmpty(),
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        title = stringResource(R.string.select_restore_file),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.cloudBackups, key = { it.containerId.orEmpty() + "/" + it.name }) { backup ->
                SelectionItemCard(
                    title = backup.containerName?.let { stringResource(R.string.cloud_backup_location, backup.name, it) }
                        ?: backup.name,
                    containerColor = LegadoTheme.colorScheme.surface,
                    onToggleSelection = { onIntent(BackupConfigIntent.RestoreNetwork(backup)) },
                )
            }
        }
    }
    IgnoreItemsSheet(
        show = state.activeSheet == BackupConfigSheet.IgnoreRestoreItems,
        title = stringResource(R.string.restore_ignore),
        ignoreItems = state.ignoreItems,
        dbIgnoreItems = state.dbIgnoreItems,
        onToggleIgnoreItem = { key, value ->
            onIntent(
                BackupConfigIntent.ToggleIgnoreItem(
                    key,
                    value
                )
            )
        },
        onToggleDbIgnoreItem = { key, value ->
            onIntent(
                BackupConfigIntent.ToggleDbIgnoreItem(
                    key,
                    value
                )
            )
        },
        onConfirm = { onIntent(BackupConfigIntent.SaveIgnoreItems) },
        onDismissRequest = { onIntent(BackupConfigIntent.SaveIgnoreItems) },
    )
    IgnoreItemsSheet(
        show = state.activeSheet == BackupConfigSheet.IgnoreBackupItems,
        title = stringResource(R.string.backup_ignore),
        ignoreItems = state.backupIgnoreItems,
        dbIgnoreItems = state.backupDbIgnoreItems,
        onToggleIgnoreItem = { key, value ->
            onIntent(
                BackupConfigIntent.ToggleBackupIgnoreItem(
                    key,
                    value
                )
            )
        },
        onToggleDbIgnoreItem = { key, value ->
            onIntent(
                BackupConfigIntent.ToggleBackupDbIgnoreItem(
                    key,
                    value
                )
            )
        },
        onConfirm = { onIntent(BackupConfigIntent.SaveBackupIgnoreItems) },
        onDismissRequest = { onIntent(BackupConfigIntent.SaveBackupIgnoreItems) },
    )
}

@Composable
private fun IgnoreItemsSheet(
    show: Boolean,
    title: String,
    ignoreItems: ImmutableList<BackupIgnoreItem>,
    dbIgnoreItems: ImmutableList<BackupIgnoreItem>,
    onToggleIgnoreItem: (String, Boolean) -> Unit,
    onToggleDbIgnoreItem: (String, Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = title,
        endAction = {
            MediumTonalButton(
                onClick = onConfirm,
                icon = Icons.Default.Save,
                contentDescription = stringResource(R.string.save),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CardTabRow(
                tabTitles = listOf(
                    stringResource(R.string.config_ignore),
                    stringResource(R.string.database_ignore),
                ),
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
            )
            when (selectedTab) {
                0 -> {
                    ignoreItems.forEach { item: BackupIgnoreItem ->
                        CheckboxItem(
                            title = item.title,
                            checked = item.checked,
                            onCheckedChange = { onToggleIgnoreItem(item.key, it) },
                        )
                    }
                }

                1 -> {
                    dbIgnoreItems.forEach { item: BackupIgnoreItem ->
                        CheckboxItem(
                            title = item.title,
                            checked = item.checked,
                            onCheckedChange = { onToggleDbIgnoreItem(item.key, it) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupConfigDialogs(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    val dialog = state.activeDialog
    val auth = dialog as? BackupConfigDialog.WebDavAuth
    AppAlertDialog(
        show = auth != null,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissDialog) },
        title = stringResource(R.string.web_dav_account),
        content = {
            auth?.let {
                Column {
                    AppTextField(
                        value = it.account,
                        onValueChange = { value ->
                            onIntent(BackupConfigIntent.EditWebDavAccount(value))
                        },
                        backgroundColor = LegadoTheme.colorScheme.surface,
                        label = stringResource(R.string.web_dav_account),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    AppTextField(
                        value = it.password,
                        onValueChange = { value ->
                            onIntent(BackupConfigIntent.EditWebDavPassword(value))
                        },
                        backgroundColor = LegadoTheme.colorScheme.surface,
                        label = stringResource(R.string.web_dav_pw),
                        visualTransformation = if (it.passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = {
                                onIntent(BackupConfigIntent.TogglePasswordVisibility)
                            }) {
                                Icon(
                                    imageVector = if (it.passwordVisible) {
                                        Icons.Filled.Visibility
                                    } else {
                                        Icons.Filled.VisibilityOff
                                    },
                                    contentDescription = stringResource(
                                        if (it.passwordVisible) R.string.hide_password
                                        else R.string.show_password
                                    ),
                                )
                            }
                        },
                    )
                }
            }
        },
        confirmText = stringResource(R.string.ok),
        onConfirm = { onIntent(BackupConfigIntent.SaveWebDavAuth) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(BackupConfigIntent.DismissDialog) },
    )

    val fallback = dialog as? BackupConfigDialog.ConfirmLocalRestoreFallback
    ConfirmDialog(
        show = fallback != null,
        title = stringResource(R.string.restore),
        text = stringResource(R.string.cloud_restore_fallback, fallback?.error.orEmpty()),
        onConfirm = { onIntent(BackupConfigIntent.ConfirmLocalRestoreFallback) },
        onDismiss = { onIntent(BackupConfigIntent.DismissDialog) },
    )

    val loading = dialog as? BackupConfigDialog.Loading
    AppAlertDialog(
        show = loading != null,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissDialog) },
        title = loading?.let { stringResource(it.titleRes) }.orEmpty(),
    )
    val password = dialog as? BackupConfigDialog.CloudSetupPassword
    if (password != null) CloudSetupPasswordDialog(password, onIntent)
    AppAlertDialog(
        show = dialog == BackupConfigDialog.CloudSetupApplied,
        title = stringResource(R.string.cloud_setup_applied),
        text = stringResource(R.string.cloud_setup_applied_summary),
        confirmText = stringResource(R.string.cloud_setup_open_backups),
        onConfirm = { onIntent(BackupConfigIntent.RequestNetworkRestore) },
        dismissText = stringResource(R.string.close),
        onDismissRequest = { onIntent(BackupConfigIntent.DismissDialog) },
        onDismiss = { onIntent(BackupConfigIntent.DismissDialog) },
    )
}

@Composable
private fun CloudSetupPasswordDialog(
    dialog: BackupConfigDialog.CloudSetupPassword,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    var password by remember(dialog) { mutableStateOf("") }
    var confirmation by remember(dialog) { mutableStateOf("") }
    val validPassword = password.length in CLOUD_SETUP_MIN_PASSWORD_LENGTH..CLOUD_SETUP_MAX_PASSWORD_LENGTH &&
            password.isNotBlank()
    val mismatch = dialog.exporting && confirmation.isNotEmpty() && confirmation != password
    val dismiss = { onIntent(BackupConfigIntent.DismissDialog) }
    AppAlertDialog(
        show = true,
        onDismissRequest = dismiss,
        title = stringResource(if (dialog.exporting) R.string.cloud_setup_export else R.string.cloud_setup_import),
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val instructions = if (dialog.exporting) {
                    stringResource(
                        R.string.cloud_setup_export_password_summary,
                        CLOUD_SETUP_MIN_PASSWORD_LENGTH,
                        CLOUD_SETUP_MAX_PASSWORD_LENGTH,
                    )
                } else {
                    stringResource(R.string.cloud_setup_import_password_summary)
                }
                AppText(instructions)
                AppTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.cloud_setup_password),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                )
                if (dialog.exporting) {
                    AppTextField(
                        value = confirmation,
                        onValueChange = { confirmation = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = stringResource(R.string.cloud_setup_confirm_password),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                    )
                }
                val error = dialog.errorRes ?: R.string.cloud_setup_password_mismatch.takeIf { mismatch }
                if (error != null) AppText(stringResource(error), color = LegadoTheme.colorScheme.error)
            }
        },
        confirmText = stringResource(if (dialog.exporting) R.string.cloud_setup_choose_destination else R.string.cloud_setup_import),
        confirmEnabled = validPassword && (!dialog.exporting || confirmation == password),
        onConfirm = { onIntent(BackupConfigIntent.SubmitCloudSetupPassword(password)) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = dismiss,
    )
}

@Composable
fun ConfirmDialog(
    show: Boolean,
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppAlertDialog(
        show = show,
        onDismissRequest = onDismiss,
        title = title,
        text = text,
        confirmText = stringResource(R.string.ok),
        onConfirm = onConfirm,
        dismissText = stringResource(R.string.cancel),
        onDismiss = onDismiss,
    )
}
