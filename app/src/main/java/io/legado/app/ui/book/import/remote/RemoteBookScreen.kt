package io.legado.app.ui.book.import.remote

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.data.entities.Server
import io.legado.app.data.entities.Book
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.model.remote.RemoteBook
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.ActionItem
import io.legado.app.ui.widget.components.AppPullToRefresh
import io.legado.app.ui.widget.components.AppRadioButton
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.EmptyMessage
import io.legado.app.ui.widget.components.SelectionActions
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.ConfirmDismissButtonsRow
import io.legado.app.ui.widget.components.button.series.MediumPlainButton
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.button.series.SmallTonalButton
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.card.SelectionItemCard
import io.legado.app.ui.widget.components.card.TextCard
import io.legado.app.ui.widget.components.list.ListScaffold
import io.legado.app.ui.widget.components.menu.AppAction
import io.legado.app.ui.widget.components.menu.AppActionGroup
import kotlinx.collections.immutable.persistentListOf
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.TinyDropdownSettingItem
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.utils.toastOnUi
import kotlinx.collections.immutable.ImmutableList
import org.json.JSONObject
import org.koin.androidx.compose.koinViewModel

sealed class RemoteBookDialog {
    data class DownloadArchive(val remoteBook: RemoteBook) : RemoteBookDialog()
    data class ReImport(val remoteBook: RemoteBook) : RemoteBookDialog()
}

sealed class RemoteBookSheet {
    data object Servers : RemoteBookSheet()
    data class ServerConfig(val server: Server?) : RemoteBookSheet()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RemoteBookRouteScreen(
    viewModel: RemoteBookViewModel = koinViewModel(),
    onBackClick: () -> Unit,
    onManageS3: () -> Unit,
    onReadBook: (Book) -> Unit,
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestOnReadBook by rememberUpdatedState(onReadBook)
    var dialogState by remember { mutableStateOf<RemoteBookDialog?>(null) }
    var showSheet by remember { mutableStateOf<RemoteBookSheet?>(null) }
    var pendingDelete by remember { mutableStateOf<Server?>(null) }
    BackHandler(enabled = uiState.canGoBack && showSheet == null && dialogState == null) {
        viewModel.dispatch(RemoteBookIntent.NavigateBack)
    }
    val selectDocTree = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        viewModel.dispatch(RemoteBookIntent.BookFolderPicked(uri))
    }

    AppAlertDialog(
        data = dialogState as? RemoteBookDialog.DownloadArchive,
        onDismissRequest = { dialogState = null },
        title = stringResource(R.string.draw),
        content = {
            AppText(stringResource(R.string.archive_not_found))
        },
        confirmText = stringResource(android.R.string.ok),
        onConfirm = { state ->
            viewModel.dispatch(RemoteBookIntent.AddBooks(setOf(state.remoteBook)))
            dialogState = null
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = { dialogState = null }
    )

    AppAlertDialog(
        data = dialogState as? RemoteBookDialog.ReImport,
        onDismissRequest = { dialogState = null },
        title = "是否重新加入书架？",
        content = {
            AppText("将会覆盖书籍")
        },
        confirmText = stringResource(android.R.string.ok),
        onConfirm = { state ->
            viewModel.dispatch(RemoteBookIntent.AddBooks(setOf(state.remoteBook)))
            dialogState = null
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = { dialogState = null }
    )

    pendingDelete?.let { server ->
        AppAlertDialog(
            show = true,
            onDismissRequest = { pendingDelete = null },
            title = stringResource(R.string.delete),
            text = stringResource(R.string.cloud_library_remove_source, server.name),
            confirmText = stringResource(R.string.delete),
            onConfirm = {
                viewModel.dispatch(RemoteBookIntent.DeleteServer(server))
                pendingDelete = null
            },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { pendingDelete = null },
        )
    }

    AppModalBottomSheet(
        show = showSheet != null,
        onDismissRequest = { showSheet = null },
        title = when (val state = showSheet) {
            is RemoteBookSheet.Servers -> stringResource(R.string.cloud_library_sources)
            is RemoteBookSheet.ServerConfig -> {
                stringResource(
                    if (state.server == null) R.string.cloud_library_add_source else R.string.cloud_library_edit_source
                )
            }
            else -> null
        },
        endAction = if (showSheet is RemoteBookSheet.Servers) {
            {
                MediumPlainButton(
                    onClick = { showSheet = RemoteBookSheet.ServerConfig(null) },
                    icon = Icons.Default.Add,
                    contentDescription = stringResource(R.string.add)
                )
            }
        } else {
            null
        }
    ) {
        when (val state = showSheet) {
            is RemoteBookSheet.Servers -> {
                ServersSheetContent(
                    servers = uiState.servers,
                    selectedServerId = uiState.selectedServerId,
                    onSelect = {
                        viewModel.dispatch(RemoteBookIntent.SelectServer(it))
                        showSheet = null
                    },
                    onEdit = { showSheet = RemoteBookSheet.ServerConfig(it) },
                    onDelete = { pendingDelete = it },
                    onDefault = {
                        viewModel.dispatch(RemoteBookIntent.SelectServer(AppConst.DEFAULT_WEBDAV_ID))
                        showSheet = null
                    }
                )
            }

            is RemoteBookSheet.ServerConfig -> {
                ServerConfigSheetContent(
                    server = state.server,
                    s3Containers = uiState.s3Containers,
                    onManageS3 = onManageS3,
                    onSave = {
                        viewModel.dispatch(RemoteBookIntent.SaveServer(it))
                        showSheet = RemoteBookSheet.Servers
                    },
                    onCancel = { showSheet = RemoteBookSheet.Servers }
                )
            }

            else -> {}
        }
    }

    LaunchedEffect(viewModel, lifecycle) {
        viewModel.dispatch(RemoteBookIntent.Initialize)
        viewModel.effects.collect { effect ->
            when (effect) {
                is RemoteBookEffect.OpenBook -> if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    latestOnReadBook(effect.book)
                }
                is RemoteBookEffect.RequestBookFolderPicker -> {
                    selectDocTree.launch(effect.initialUri)
                }

                is RemoteBookEffect.ShowArchiveEntries -> {
                    context.selector(R.string.start_read, effect.fileNames) { _, name, _ ->
                        viewModel.dispatch(
                            RemoteBookIntent.ArchiveEntrySelected(effect.fileDoc, name)
                        )
                    }
                }

                is RemoteBookEffect.ShowImportArchiveDialog -> {
                    context.alert(R.string.draw, R.string.no_book_found_bookshelf) {
                        okButton {
                            viewModel.dispatch(
                                RemoteBookIntent.ImportArchiveConfirmed(
                                    effect.fileDoc,
                                    effect.fileName
                                )
                            )
                        }
                        noButton()
                    }
                }

                is RemoteBookEffect.ShowDownloadArchiveDialog -> {
                    dialogState = RemoteBookDialog.DownloadArchive(effect.remoteBook)
                }

                is RemoteBookEffect.ShowToast -> context.toastOnUi(effect.message)
            }
        }
    }

    RemoteBookScreen(
        state = uiState,
        onIntent = viewModel::dispatch,
        onBackClick = {
            if (uiState.canGoBack) viewModel.dispatch(RemoteBookIntent.NavigateBack) else onBackClick()
        },
        onOpenServers = { showSheet = RemoteBookSheet.Servers },
        onRequestReimport = { dialogState = RemoteBookDialog.ReImport(it) },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RemoteBookScreen(
    state: RemoteBookUiState,
    onIntent: (RemoteBookIntent) -> Unit,
    onBackClick: () -> Unit,
    onOpenServers: () -> Unit,
    onRequestReimport: (RemoteBook) -> Unit,
) {
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()

    ListScaffold(
        title = stringResource(R.string.cloud_library),
        state = state,
        scrollBehavior = scrollBehavior,
        onBackClick = onBackClick,
        onSearchToggle = { onIntent(RemoteBookIntent.SearchToggle(it)) },
        onSearchQueryChange = { onIntent(RemoteBookIntent.SearchChange(it)) },
        searchPlaceholder = stringResource(R.string.search),
        topBarActions = {
            TopBarActionButton(
                onClick = onOpenServers,
                imageVector = Icons.Default.Storage,
                contentDescription = stringResource(R.string.cloud_library_sources)
            )
        },
        menuGroups = persistentListOf(
            AppActionGroup(
                id = "remote_book_sort",
                actions = persistentListOf(
                    AppAction(
                        "sort_name",
                        stringResource(R.string.sort_by_name),
                        selected = state.sortKey == RemoteBookSort.Name,
                    ),
                    AppAction(
                        "sort_default",
                        stringResource(R.string.sort_by_time),
                        selected = state.sortKey == RemoteBookSort.Default,
                    ),
                ),
            ),
        ),
        onMenuAction = { id ->
            when (id) {
                "sort_name" -> onIntent(RemoteBookIntent.SortToggle(RemoteBookSort.Name))
                "sort_default" -> onIntent(RemoteBookIntent.SortToggle(RemoteBookSort.Default))
            }
        },
        bottomContent = {
            PathNavigationBar(
                pathNames = state.pathNames,
                canGoBack = state.canGoBack,
                onNavigateBack = { onIntent(RemoteBookIntent.NavigateBack) },
                onNavigateToLevel = { onIntent(RemoteBookIntent.NavigateToLevel(it)) }
            )
        },
        selectionActions = SelectionActions(
            onClearSelection = { onIntent(RemoteBookIntent.ClearSelection) },
            onSelectAll = { onIntent(RemoteBookIntent.SelectAll) },
            onSelectInvert = { onIntent(RemoteBookIntent.SelectInvert) },
            primaryAction = ActionItem(
                text = stringResource(R.string.cloud_library_import),
                icon = Icons.Default.CloudDownload,
                onClick = {
                    val selectedBooks = state.items
                        .filter { it.id in state.selectedIds }
                        .map { it.remoteBook }
                        .toSet()
                    onIntent(RemoteBookIntent.AddBooks(selectedBooks))
                }
            ),
            secondaryActions = emptyList()
        ),
        onAddClick = null,
    ) { paddingValues ->
        AppPullToRefresh(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            isRefreshing = state.isLoading,
            onRefresh = { onIntent(RemoteBookIntent.Refresh) },
            topPadding = paddingValues.calculateTopPadding(),
            scrollBehavior = scrollBehavior
        ) {
            if (state.items.isEmpty()) {
                if (state.isLoading) {
                    AppCircularProgressIndicator(modifier = Modifier
                        .fillMaxSize()
                        .wrapContentSize(Alignment.Center))
                } else {
                    EmptyMessage(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        message = state.connectionError ?: stringResource(R.string.empty)
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.items, key = { it.id }) { itemUi ->
                        val book = itemUi.remoteBook
                        RemoteBookItem(
                            modifier = Modifier.animateItem(),
                            item = itemUi,
                            isSelected = itemUi.id in state.selectedIds,
                            onClick = {
                                onIntent(RemoteBookIntent.OpenItem(book))
                            },
                            onAddClick = { remoteBook ->
                                onIntent(RemoteBookIntent.AddBooks(setOf(remoteBook)))
                            },
                            onUpdateClick = { remoteBook ->
                                onRequestReimport(remoteBook)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ServersSheetContent(
    servers: ImmutableList<RemoteLibrarySourceItem>,
    selectedServerId: Long,
    onSelect: (Long) -> Unit,
    onEdit: (Server) -> Unit,
    onDelete: (Server) -> Unit,
    onDefault: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 8.dp)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            item {
                ServerItem(
                    name = stringResource(R.string.cloud_library_default_webdav),
                    url = stringResource(R.string.cloud_library_default_description),
                    isSelected = selectedServerId == AppConst.DEFAULT_WEBDAV_ID,
                    onClick = onDefault
                )
            }
            items(servers, key = { it.id }) { source ->
                val server = remember(source) { source.server() }
                ServerItem(
                    name = server.name,
                    url = when (server.type) {
                        Server.TYPE.WEBDAV -> server.getWebDavConfig()?.url
                        Server.TYPE.S3 -> server.getS3Config()?.let { "S3 · /${it.folder.trim('/')}" }
                    },
                    isSelected = server.id == selectedServerId,
                    onClick = { onSelect(server.id) },
                    onEdit = { onEdit(server) },
                    onDelete = { onDelete(server) }
                )
            }
        }
    }
}

@Composable
private fun ServerItem(
    name: String,
    url: String?,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    SelectionItemCard(
        title = name,
        subtitle = url,
        isSelected = isSelected,
        onToggleSelection = onClick,
        leadingContent = {
            AppRadioButton(
                selected = isSelected,
                onClick = null
            )
        },
        trailingAction = if (onEdit != null || onDelete != null) {
            {
                Row {
                    onEdit?.let {
                        SmallPlainButton(
                            onClick = it,
                            icon = Icons.Default.Edit,
                            contentDescription = stringResource(R.string.edit)
                        )
                    }
                    onDelete?.let {
                        SmallPlainButton(
                            onClick = it,
                            icon = Icons.Default.Delete,
                            contentDescription = stringResource(R.string.delete)
                        )
                    }
                }
            }
        } else {
            null
        },
        containerColor = LegadoTheme.colorScheme.onSheetContent,
        selectedContainerColor = LegadoTheme.colorScheme.secondaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    )
}

@Composable
private fun ServerConfigSheetContent(
    server: Server?,
    s3Containers: ImmutableList<Pair<String, String>>,
    onManageS3: () -> Unit,
    onSave: (Server) -> Unit,
    onCancel: () -> Unit
) {
    var name by remember { mutableStateOf(server?.name ?: "") }
    var provider by remember { mutableStateOf(server?.type ?: Server.TYPE.WEBDAV) }
    val configJson = remember { runCatching { server?.getConfigJsonObject() }.getOrNull() ?: JSONObject() }
    var url by remember { mutableStateOf(configJson.optString("url")) }
    var username by remember { mutableStateOf(configJson.optString("username")) }
    var password by remember { mutableStateOf(configJson.optString("password")) }
    var passwordVisible by remember { mutableStateOf(false) }
    var containerId by remember { mutableStateOf(configJson.optString("containerId")) }
    var folder by remember { mutableStateOf(configJson.optString("folder")) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
    ) {
        AppTextField(
            value = name,
            onValueChange = { name = it },
            backgroundColor = LegadoTheme.colorScheme.onSheetContent,
            label = stringResource(R.string.name),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Spacer(modifier = Modifier.height(8.dp))
        TinyDropdownSettingItem(
            title = stringResource(R.string.cloud_storage_type),
            selectedValue = provider.name,
            displayEntries = arrayOf("WebDAV", "S3"),
            entryValues = arrayOf(Server.TYPE.WEBDAV.name, Server.TYPE.S3.name),
            onValueChange = { provider = Server.TYPE.valueOf(it) },
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (provider == Server.TYPE.S3) {
            if (s3Containers.isNotEmpty()) {
                TinyDropdownSettingItem(
                    title = stringResource(R.string.cloud_library_s3_container),
                    selectedValue = containerId,
                    selectedDisplay = if (s3Containers.none { it.first == containerId }) {
                        stringResource(R.string.cloud_library_select_container)
                    } else null,
                    displayEntries = s3Containers.map { it.second }.toTypedArray(),
                    entryValues = s3Containers.map { it.first }.toTypedArray(),
                    onValueChange = { containerId = it },
                )
                AppTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = stringResource(R.string.cloud_library_s3_folder),
                    backgroundColor = LegadoTheme.colorScheme.onSheetContent,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
            ClickableSettingItem(title = stringResource(R.string.s3_container_manage), onClick = onManageS3)
        } else {
            AppTextField(
                value = url,
                onValueChange = { url = it },
                backgroundColor = LegadoTheme.colorScheme.onSheetContent,
                label = "URL",
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))
            AppTextField(
                value = username,
                onValueChange = { username = it },
                backgroundColor = LegadoTheme.colorScheme.onSheetContent,
                label = stringResource(R.string.cloud_library_username),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))
            AppTextField(
                value = password,
                onValueChange = { password = it },
                backgroundColor = LegadoTheme.colorScheme.onSheetContent,
                label = stringResource(R.string.cloud_library_password),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = stringResource(
                                if (passwordVisible) R.string.hide_password else R.string.show_password
                            )
                        )
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        ConfirmDismissButtonsRow(
            modifier = Modifier.fillMaxWidth(),
            onDismiss = onCancel,
            onConfirm = {
                val newServer = server?.copy(name = name.trim(), type = provider)
                    ?: Server(name = name.trim(), type = provider)
                val newConfig = JSONObject().apply {
                    if (provider == Server.TYPE.S3) {
                        put("containerId", containerId)
                        put("folder", folder.trim().trim('/'))
                    } else {
                        put("url", url.trim())
                        put("username", username)
                        put("password", password)
                    }
                }
                newServer.config = newConfig.toString()
                onSave(newServer)
            },
            dismissText = stringResource(android.R.string.cancel),
            confirmText = stringResource(R.string.save),
            confirmEnabled = name.isNotBlank() && if (provider == Server.TYPE.S3) {
                s3Containers.any { it.first == containerId }
            } else url.isNotBlank(),
        )
    }
}

@Composable
private fun PathNavigationBar(
    pathNames: List<String>,
    canGoBack: Boolean,
    onNavigateBack: () -> Unit,
    onNavigateToLevel: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
            .animateContentSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GlassCard(
            modifier = Modifier.weight(1f),
            containerColor = LegadoTheme.colorScheme.surfaceContainer,
            cornerRadius = 12.dp,
        ) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(pathNames) { index, name ->
                    val isLast = index == pathNames.lastIndex

                    AppText(
                        text = name,
                        style = LegadoTheme.typography.labelSmall,
                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isLast)
                            LegadoTheme.colorScheme.primary
                        else
                            LegadoTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .then(
                                if (!isLast)
                                    Modifier.clickable { onNavigateToLevel(index) }
                                else Modifier
                            )
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    )

                    if (!isLast) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = LegadoTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                }
            }
        }

        if (canGoBack) {
            SmallTonalButton(
                onClick = onNavigateBack,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.a11y_parent_folder)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteBookItem(
    modifier: Modifier = Modifier,
    item: RemoteBookItemUi,
    isSelected: Boolean,
    onClick: () -> Unit,
    onAddClick: (RemoteBook) -> Unit,
    onUpdateClick: (RemoteBook) -> Unit
) {
    val book = item.remoteBook
    val containerColor = if (isSelected) {
        LegadoTheme.colorScheme.secondaryContainer
    } else {
        LegadoTheme.colorScheme.surfaceContainer
    }

    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        onClick = onClick,
        containerColor = containerColor
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Icon(
                imageVector = when {
                    book.isDir -> Icons.Default.Folder
                    book.isOnBookShelf -> Icons.Outlined.Book
                    else -> Icons.Outlined.Description
                },
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (book.isDir) {
                    LegadoTheme.colorScheme.primary
                } else {
                    LegadoTheme.colorScheme.onSurfaceVariant
                }
            )

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f)
            ) {

                AppText(
                    text = item.nameWithoutExtension,
                    style = LegadoTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (!book.isDir) {

                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {

                        if (book.contentType.isNotEmpty()) {
                            TextCard(
                                text = book.contentType.uppercase(),
                                textStyle = LegadoTheme.typography.labelSmall,
                                horizontalPadding = 4.dp,
                                verticalPadding = 2.dp,
                                cornerRadius = 4.dp,
                                icon = null,
                                backgroundColor = LegadoTheme.colorScheme.surfaceContainerHighest
                            )

                            Spacer(modifier = Modifier.width(6.dp))
                        }

                        AppText(
                            text = listOf(item.formattedSize, item.formattedDate)
                                .filter(String::isNotBlank).joinToString(" · "),
                            style = LegadoTheme.typography.labelMedium,
                            color = LegadoTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!book.isDir) {
                Spacer(modifier = Modifier.width(8.dp))

                SmallPlainButton(
                    onClick = {
                        if (book.isOnBookShelf) {
                            onUpdateClick(book)
                        } else {
                            onAddClick(book)
                        }
                    },
                    icon = if (book.isOnBookShelf)
                        Icons.Outlined.CloudSync
                    else
                        Icons.Outlined.AddCircleOutline,
                    contentDescription = stringResource(
                        if (book.isOnBookShelf) R.string.cloud_library_update else R.string.cloud_library_import
                    ),
                )
            }
        }
    }
}
