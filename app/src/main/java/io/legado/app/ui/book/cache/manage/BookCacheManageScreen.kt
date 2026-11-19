package io.legado.app.ui.book.cache.manage

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import io.legado.app.R
import io.legado.app.data.entities.BookGroup
import io.legado.app.domain.model.CloudCachedBook
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppFloatingActionButton
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.SearchBar
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.SecondaryButton
import io.legado.app.ui.widget.components.button.series.SmallTonalButton
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.card.TextCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.lazylist.FastScrollLazyColumn
import io.legado.app.ui.widget.components.list.ListUiState
import io.legado.app.ui.widget.components.menu.AppChoiceDropdown
import io.legado.app.ui.widget.components.menu.AppChoiceOption
import io.legado.app.ui.widget.components.menu.AppMenuAnchor
import io.legado.app.ui.widget.components.privacy.rememberPrivateLockedBookUrls
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.progressIndicator.AppLinearProgressIndicator
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.DynamicTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.utils.toastOnUi
import kotlinx.collections.immutable.toImmutableList
import org.koin.androidx.compose.koinViewModel

private const val CLOUD_BOOK_PREVIEW_LIMIT = 10

private data class BookCacheManageListState(
    override val items: List<BookCacheBookItem> = emptyList(),
    override val selectedIds: Set<Any> = emptySet(),
    override val searchKey: String = "",
    override val isSearch: Boolean = false,
    override val isLoading: Boolean = false,
) : ListUiState<BookCacheBookItem>

@Composable
fun BookCacheManageRouteScreen(
    onBackClick: () -> Unit,
    onOpenCloudSettings: () -> Unit,
    viewModel: BookCacheManageViewModel = koinViewModel()
) {
    LaunchedEffect(Unit) {
        viewModel.onIntent(BookCacheManageIntent.Initialize)
    }
    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is BookCacheManageEffect.ShowMessage -> context.toastOnUi(effect.message)
                is BookCacheManageEffect.CloudMessage -> context.toastOnUi(
                    effect.detail?.let { resources.getString(effect.text, it) }
                        ?: resources.getString(effect.text)
                )
            }
        }
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    BookCacheManageScreen(
        state = state,
        onBackClick = onBackClick,
        onOpenCloudSettings = dropUnlessResumed(block = onOpenCloudSettings),
        onIntent = viewModel::onIntent
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookCacheManageScreen(
    state: BookCacheManageUiState,
    onBackClick: () -> Unit,
    onOpenCloudSettings: () -> Unit,
    onIntent: (BookCacheManageIntent) -> Unit,
) {
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    var pendingDeleteBook by remember { mutableStateOf<BookCacheBookItem?>(null) }
    var pendingDeleteChapter by remember { mutableStateOf<Pair<BookCacheBookItem, BookCacheChapterItem>?>(null) }
    var isSearchMode by remember { mutableStateOf(false) }
    var searchKey by remember { mutableStateOf("") }
    var selectedGroupId by remember { mutableStateOf(BookGroup.IdAll) }
    var cloudSearchKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showAllCloudBooks by rememberSaveable(searchKey, cloudSearchKey, selectedGroupId) {
        mutableStateOf(false)
    }

    val allBooks = remember(state.shelfBooks, state.notShelfBooks, state.cloud.books) {
        val local = state.shelfBooks + state.notShelfBooks
        val localUrls = local.mapTo(hashSetOf()) { it.bookUrl }
        local + state.cloud.books.values.filterNot { it.bookUrl in localUrls }.map { it.toCloudOnlyBook() }
    }
    val lockedBookUrls = rememberPrivateLockedBookUrls(remember(allBooks) { allBooks.map { it.bookUrl } })
    val visibleBooks = remember(allBooks, lockedBookUrls) { allBooks.redactLocked(lockedBookUrls) }
    val query = if (isSearchMode) searchKey.trim() else ""
    val filteredBooks = remember(visibleBooks, query, selectedGroupId) {
        visibleBooks.filter { book ->
            val matchesGroup = when (selectedGroupId) {
                BookGroup.IdAll -> true
                BookGroup.IdNetNone -> !book.isNotShelf && !book.isVideo && book.group == 0L
                else -> !book.isNotShelf && (book.group and selectedGroupId) > 0L
            }
            matchesGroup && book.matchesQuery(query)
        }
    }
    val filteredShelfBooks = remember(filteredBooks) { filteredBooks.filter { !it.isNotShelf && !it.cloudOnly } }
    val filteredNotShelfBooks = remember(filteredBooks) { filteredBooks.filter { it.isNotShelf && !it.cloudOnly } }
    val cloudQuery = cloudSearchKey?.trim().orEmpty()
    val cloudOnlyBooks = remember(filteredBooks, cloudQuery) {
        filteredBooks.filter { it.cloudOnly && it.matchesQuery(cloudQuery) }
    }
    val shownCloudOnlyBooks = remember(cloudOnlyBooks, showAllCloudBooks) {
        if (showAllCloudBooks) cloudOnlyBooks else cloudOnlyBooks.take(CLOUD_BOOK_PREVIEW_LIMIT)
    }
    val hasRunningDownload = filteredBooks.any { it.hasActiveDownload }
    val hasDownloadTarget = filteredBooks.any { !it.cloudOnly && it.cachedCount < it.totalCount }
    val listUiState = remember(filteredBooks, searchKey, isSearchMode) {
        BookCacheManageListState(
            items = filteredBooks,
            searchKey = searchKey,
            isSearch = isSearchMode,
        )
    }
    val bookshelfSectionTitle = stringResource(R.string.cache_section_bookshelf)
    val bookshelfSectionEmptyText = stringResource(R.string.cache_empty_bookshelf)
    val notBookshelfSectionTitle = stringResource(R.string.cache_section_not_in_bookshelf)
    val notBookshelfSectionEmptyText = stringResource(R.string.cache_empty_not_in_bookshelf)
    val cloudOnlySectionTitle = stringResource(R.string.cloud_cache_only)
    val cloudOnlySectionEmptyText = stringResource(R.string.cloud_cache_search_empty)
    val allGroupText = stringResource(R.string.all)
    val noGroupText = stringResource(R.string.net_no_group)
    val groupOptions = remember(state.groups, allGroupText, noGroupText) {
        listOf(
            BookGroup.IdAll to allGroupText,
            BookGroup.IdNetNone to noGroupText,
        ) + state.groups.map { it.groupId to it.groupName }
    }
    // 分组 id 是 Long（位掩码），菜单入口用字符串稳定 ID，边界在这一层转换。
    val groupChoices = remember(groupOptions) {
        groupOptions
            .map { (id, name) -> AppChoiceOption(id = id.toString(), label = name) }
            .toImmutableList()
    }

    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            DynamicTopAppBar(
                title = stringResource(R.string.cache_management),
                subtitle = state.downloadSummary.takeIf { it.isNotBlank() },
                state = listUiState,
                onBackClick = onBackClick,
                onSearchToggle = { active ->
                    isSearchMode = active
                    if (active) cloudSearchKey = null else searchKey = ""
                },
                onSearchQueryChange = { searchKey = it },
                searchPlaceholder = stringResource(R.string.search_book_key),
                onClearSelection = {},
                topBarActions = {
                    AppChoiceDropdown(
                        options = groupChoices,
                        selectedId = selectedGroupId.toString(),
                        onSelect = {
                            selectedGroupId = it.toLong()
                            if (selectedGroupId != BookGroup.IdAll) cloudSearchKey = null
                        },
                        title = stringResource(R.string.a11y_group_filter),
                        anchor = AppMenuAnchor.Icon,
                    ) {
                        AppIcon(
                            imageVector = AppIcons.Filter,
                            contentDescription = stringResource(R.string.a11y_group_filter),
                        )
                    }
                    TopBarActionButton(
                        onClick = { onIntent(BookCacheManageIntent.Refresh) },
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.refresh)
                    )
                },
                scrollBehavior = scrollBehavior
            )
        },
        floatingActionButton = {
            if (hasRunningDownload || hasDownloadTarget) {
                AppFloatingActionButton(
                    onClick = {
                        if (hasRunningDownload) {
                            onIntent(BookCacheManageIntent.StopAllDownloads)
                        } else {
                            onIntent(BookCacheManageIntent.StartAllDownloads)
                        }
                    },
                    icon = if (hasRunningDownload) Icons.Default.Stop else Icons.Default.Download,
                    tooltipText = stringResource(
                        if (hasRunningDownload) {
                            R.string.stop_download
                        } else {
                            R.string.start_download
                        }
                    )
                )
            }
        }
    ) { paddingValues ->
        if (state.isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                AppCircularProgressIndicator()
            }
        } else {
            FastScrollLazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = adaptiveContentPadding(
                    top = paddingValues.calculateTopPadding(),
                    bottom = paddingValues.calculateBottomPadding() + 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!state.cloud.configured) {
                    item("cloud-cache-settings") {
                        ClickableSettingItem(
                            title = stringResource(R.string.cloud_storage),
                            description = stringResource(R.string.cloud_cache_configure),
                            onClick = onOpenCloudSettings,
                        )
                    }
                }
                if (state.cloud.loading || state.cloud.error != null) {
                    item("cloud-cache-status") {
                        val status = state.cloud.error?.let { stringResource(R.string.cloud_cache_error, it) }
                            ?: stringResource(R.string.cloud_cache_loading)
                        AppText(
                            text = status,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            color = if (state.cloud.error != null) LegadoTheme.colorScheme.error
                            else LegadoTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                cacheSection(
                    title = bookshelfSectionTitle,
                    emptyText = bookshelfSectionEmptyText,
                    books = filteredShelfBooks,
                    cloud = state.cloud,
                    lockedBookUrls = lockedBookUrls,
                    expandedBookUrls = state.expandedBookUrls,
                    chaptersByBookUrl = state.chaptersByBookUrl,
                    onToggleExpanded = { bookUrl ->
                        onIntent(BookCacheManageIntent.ToggleBookExpanded(bookUrl))
                    },
                    onIntent = onIntent,
                    onDeleteBook = { pendingDeleteBook = it },
                    onDeleteChapter = { book, chapter -> pendingDeleteChapter = book to chapter }
                )
                if (selectedGroupId == BookGroup.IdAll) {
                    cacheSection(
                        title = notBookshelfSectionTitle,
                        emptyText = notBookshelfSectionEmptyText,
                        books = filteredNotShelfBooks,
                        cloud = state.cloud,
                        lockedBookUrls = lockedBookUrls,
                        expandedBookUrls = state.expandedBookUrls,
                        chaptersByBookUrl = state.chaptersByBookUrl,
                        onToggleExpanded = { bookUrl ->
                            onIntent(BookCacheManageIntent.ToggleBookExpanded(bookUrl))
                        },
                        onIntent = onIntent,
                        onDeleteBook = { pendingDeleteBook = it },
                        onDeleteChapter = { book, chapter ->
                            pendingDeleteChapter = book to chapter
                        }
                    )
                    if (cloudOnlyBooks.isNotEmpty() || cloudSearchKey != null) {
                        cacheSection(
                            title = cloudOnlySectionTitle,
                            emptyText = cloudOnlySectionEmptyText,
                            books = shownCloudOnlyBooks,
                            cloud = state.cloud,
                            lockedBookUrls = lockedBookUrls,
                            expandedBookUrls = state.expandedBookUrls,
                            chaptersByBookUrl = state.chaptersByBookUrl,
                            onToggleExpanded = { onIntent(BookCacheManageIntent.ToggleBookExpanded(it)) },
                            onIntent = onIntent,
                            onDeleteBook = {},
                            onDeleteChapter = { _, _ -> },
                            header = {
                                CloudCacheSectionHeader(
                                    title = cloudOnlySectionTitle,
                                    query = cloudSearchKey,
                                    onQueryChange = { cloudSearchKey = it },
                                    onToggleSearch = {
                                        if (cloudSearchKey == null) {
                                            isSearchMode = false
                                            searchKey = ""
                                            cloudSearchKey = ""
                                        } else {
                                            cloudSearchKey = null
                                        }
                                    },
                                )
                            },
                        )
                        if (shownCloudOnlyBooks.size < cloudOnlyBooks.size) {
                            item("cloud-cache-show-all") {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    SecondaryButton(
                                        onClick = { showAllCloudBooks = true },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        text = stringResource(R.string.show_all),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    DeleteBookCacheDialog(
        item = pendingDeleteBook,
        onConfirm = { item ->
            onIntent(BookCacheManageIntent.DeleteBookCache(item.bookUrl))
            pendingDeleteBook = null
        },
        onDismiss = { pendingDeleteBook = null }
    )
    DeleteChapterCacheDialog(
        item = pendingDeleteChapter,
        onConfirm = { book, chapter ->
            onIntent(
                BookCacheManageIntent.DeleteChapterCache(
                    book.bookUrl,
                    chapter.chapterUrl,
                    chapter.title,
                    chapter.index,
                )
            )
            pendingDeleteChapter = null
        },
        onDismiss = { pendingDeleteChapter = null }
    )
}

/**
 * 私密且未获准的书：**书名与作者置空**。
 *
 * 不留占位条，也不显示"已隐藏"字样；条目本身保留，否则用户没法清掉这本书的缓存。
 */
private fun List<BookCacheBookItem>.redactLocked(
    lockedBookUrls: Set<String>,
): List<BookCacheBookItem> = if (lockedBookUrls.isEmpty()) {
    this
} else {
    map { if (it.bookUrl in lockedBookUrls) it.copy(name = "", author = "") else it }
}

private fun CloudCachedBook.toCloudOnlyBook() = BookCacheBookItem(
    bookUrl = bookUrl,
    name = name,
    author = author,
    totalCount = totalChapterCount,
    cachedCount = 0,
    cachedFileCount = 0,
    waitingCount = 0,
    downloadingCount = 0,
    pausedCount = 0,
    errorCount = 0,
    isNotShelf = true,
    group = 0L,
    origin = origin,
    supportsCloudCache = true,
    cloudOnly = true,
)

private fun BookCacheBookItem.matchesQuery(query: String): Boolean =
    query.isEmpty() || name.contains(query, ignoreCase = true) || author.contains(query, ignoreCase = true)

@Composable
private fun CacheSectionHeader(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppText(
            text = title,
            modifier = Modifier.weight(1f).padding(vertical = 4.dp),
            style = LegadoTheme.typography.titleSmallEmphasized,
            color = LegadoTheme.colorScheme.primary,
        )
        action?.invoke()
    }
}

@Composable
private fun CloudCacheSectionHeader(
    title: String,
    query: String?,
    onQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
) {
    Column {
        CacheSectionHeader(title) {
            val searchLabel = stringResource(
                if (query == null) R.string.cloud_cache_search else R.string.close,
            )
            IconButton(
                onClick = onToggleSearch,
                modifier = Modifier.semantics { contentDescription = searchLabel },
            ) {
                AppIcon(
                    imageVector = if (query == null) AppIcons.Search else AppIcons.Close,
                    contentDescription = null,
                )
            }
        }
        if (query != null) {
            SearchBar(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = stringResource(R.string.search_book_key),
            )
        }
    }
}

private fun LazyListScope.cacheSection(
    title: String,
    emptyText: String,
    books: List<BookCacheBookItem>,
    cloud: CloudCacheUiState,
    lockedBookUrls: Set<String>,
    expandedBookUrls: Set<String>,
    chaptersByBookUrl: Map<String, List<BookCacheChapterItem>>,
    onToggleExpanded: (String) -> Unit,
    onIntent: (BookCacheManageIntent) -> Unit,
    onDeleteBook: (BookCacheBookItem) -> Unit,
    onDeleteChapter: (BookCacheBookItem, BookCacheChapterItem) -> Unit,
    header: @Composable () -> Unit = { CacheSectionHeader(title) },
) {
    item(key = "$title-header") { header() }
    if (books.isEmpty()) {
        item(key = "$title-empty") {
            TextCard(
                text = emptyText,
                modifier = Modifier.fillMaxWidth(),
                verticalPadding = 12.dp,
                horizontalPadding = 12.dp
            )
        }
    } else {
        books.forEach { item ->
            val bookUrl = item.bookUrl
            val locked = bookUrl in lockedBookUrls
            val expanded = !locked && expandedBookUrls.contains(bookUrl)
            val cloudBook = cloud.books[bookUrl]?.takeIf { it.matchesSource(bookUrl, item.origin) && !locked }
            val supportsCloud = cloud.configured && item.supportsCloudCache && !locked
            item(key = "$title-book-$bookUrl") {
                BookCacheBookCard(
                    item = item,
                    expanded = expanded,
                    cloudCount = (cloudBook?.cachedChapterCount ?: 0).takeIf { cloud.loaded && supportsCloud },
                    canUpload = supportsCloud && !item.cloudOnly && item.cachedFileCount > 0,
                    canRestore = supportsCloud && cloudBook != null,
                    transferRunning = cloud.transferring != null,
                    transferForBook = cloud.transferring == bookUrl,
                    onToggleExpanded = { onToggleExpanded(bookUrl) },
                    onIntent = onIntent,
                    onDeleteBook = onDeleteBook,
                    modifier = Modifier.animateItem()
                )
            }
            if (expanded) {
                val local = chaptersByBookUrl[bookUrl].orEmpty()
                val remote = cloud.chapters[bookUrl].orEmpty().takeIf { cloudBook != null }
                val remoteByUrl = remote?.associateBy { it.url }.orEmpty()
                val localUrls = local.mapTo(hashSetOf()) { it.chapterUrl }
                val remoteOnly = remote.orEmpty().filterNot { it.url in localUrls }.map {
                    BookCacheChapterItem(
                        chapterUrl = it.url, title = it.title, index = it.index, isCached = false,
                        isWaiting = false, isDownloading = false, isPaused = false, isError = false, inLocalToc = false,
                    )
                }
                if (cloudBook != null && bookUrl !in cloud.chapters) {
                    item(key = "$title-cloud-toc-$bookUrl") {
                        AppText(
                            stringResource(R.string.cloud_cache_toc_pending),
                            modifier = Modifier.padding(horizontal = 12.dp),
                            style = LegadoTheme.typography.bodySmall,
                        )
                    }
                }
                items(
                    items = local + remoteOnly,
                    key = { chapter -> "$title-chapter-$bookUrl-${chapter.chapterUrl}" }
                ) { chapter ->
                    BookCacheChapterRow(
                        item = chapter,
                        cloudCached = when {
                            cloudBook != null && bookUrl in cloud.chapters -> remoteByUrl[chapter.chapterUrl]?.cached == true
                            cloudBook == null && cloud.loaded && supportsCloud -> false
                            else -> null
                        },
                        modifier = Modifier.animateItem(),
                        onDownload = {
                            onIntent(
                                BookCacheManageIntent.DownloadChapter(
                                    bookUrl,
                                    chapter.index
                                )
                            )
                        },
                        onStop = {
                            onIntent(
                                BookCacheManageIntent.StopChapterDownload(
                                    bookUrl,
                                    chapter.index
                                )
                            )
                        },
                        onDelete = { onDeleteChapter(item, chapter) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BookCacheBookCard(
    item: BookCacheBookItem,
    expanded: Boolean,
    cloudCount: Int?,
    canUpload: Boolean,
    canRestore: Boolean,
    transferRunning: Boolean,
    transferForBook: Boolean,
    onToggleExpanded: () -> Unit,
    onIntent: (BookCacheManageIntent) -> Unit,
    onDeleteBook: (BookCacheBookItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        label = "BookCacheExpandArrow"
    )
    val progressPercent = (item.progress * 100).toInt().coerceIn(0, 100)
    val statusSummary = stringResource(
        R.string.cache_download_status_summary,
        item.downloadingCount,
        item.waitingCount,
        item.pausedCount,
        item.errorCount
    )
    val progressDescription = stringResource(
        R.string.cache_progress_description,
        item.cachedCount,
        item.totalCount,
        progressPercent
    )
    val cloudSummary = cloudCount?.let { stringResource(R.string.cloud_cache_book_count, item.cachedTextCount, it) }
    val expandedState = stringResource(
        if (expanded) R.string.a11y_expanded else R.string.a11y_collapsed
    )
    val bookDescription = stringResource(
        R.string.a11y_cache_book_item,
        item.name,
        item.author,
        cloudSummary ?: progressDescription,
        statusSummary
    )
    NormalCard(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = bookDescription
                stateDescription = expandedState
                role = Role.Button
            },
        onClick = onToggleExpanded,
        containerColor = LegadoTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppIcon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer(rotationZ = arrowRotation)
                )
                Column(modifier = Modifier.weight(1f)) {
                    AppText(
                        text = item.name,
                        style = LegadoTheme.typography.titleSmallEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    AppText(
                        text = item.author,
                        style = LegadoTheme.typography.labelSmallEmphasized,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextCard(
                    text = "${item.cachedCount}/${item.totalCount}",
                    backgroundColor = LegadoTheme.colorScheme.cardContainer,
                )
            }
            if (!item.cloudOnly) {
                AppLinearProgressIndicator(
                    progress = item.progress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = progressDescription
                            progressBarRangeInfo = ProgressBarRangeInfo(item.progress, 0f..1f)
                        }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppText(
                        text = statusSummary,
                        modifier = Modifier.weight(1f),
                        style = LegadoTheme.typography.labelMediumEmphasized,
                        color = LegadoTheme.colorScheme.onSurfaceVariant
                    )
                    if (item.hasDownloadTask || item.cachedCount < item.totalCount) {
                        SmallTonalButton(
                            onClick = {
                                if (item.hasActiveDownload) {
                                    onIntent(BookCacheManageIntent.StopBookDownload(item.bookUrl))
                                } else {
                                    onIntent(BookCacheManageIntent.StartBookDownload(item.bookUrl))
                                }
                            },
                            icon = if (item.hasActiveDownload) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = when {
                                item.hasActiveDownload -> stringResource(
                                    R.string.pause_book_download,
                                    item.name
                                )
                                item.isPaused -> stringResource(
                                    R.string.resume_book_download,
                                    item.name
                                )
                                else -> stringResource(R.string.start_book_download, item.name)
                            }
                        )
                    }
                    SmallTonalButton(
                        onClick = { onDeleteBook(item) },
                        icon = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.delete_book_cache, item.name)
                    )
                }
            }
            if (cloudSummary != null || canUpload || canRestore || transferForBook) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppText(
                        text = if (transferForBook) stringResource(R.string.cloud_cache_transferring)
                        else cloudSummary.orEmpty(),
                        modifier = Modifier.weight(1f),
                        style = LegadoTheme.typography.labelMediumEmphasized,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                    )
                    if (canUpload) {
                        IconButton(
                            onClick = { onIntent(BookCacheManageIntent.UploadCloudCache(item.bookUrl)) },
                            enabled = !transferRunning,
                        ) {
                            AppIcon(
                                imageVector = Icons.Default.CloudUpload,
                                contentDescription = stringResource(R.string.cloud_cache_upload, item.name),
                            )
                        }
                    }
                    if (canRestore) {
                        IconButton(
                            onClick = { onIntent(BookCacheManageIntent.RestoreCloudCache(item.bookUrl)) },
                            enabled = !transferRunning,
                        ) {
                            AppIcon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = stringResource(R.string.cloud_cache_download, item.name),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookCacheChapterRow(
    item: BookCacheChapterItem,
    cloudCached: Boolean?,
    modifier: Modifier = Modifier,
    onDownload: () -> Unit,
    onStop: () -> Unit,
    onDelete: () -> Unit,
) {
    val localStatus = chapterStatusText(item)
    val statusText = if (cloudCached == null) localStatus else stringResource(
        R.string.cloud_cache_chapter_status,
        localStatus,
        stringResource(if (cloudCached) R.string.cloud_cache_cached else R.string.not_cached),
    )
    val chapterDescription = stringResource(
        R.string.a11y_cache_chapter_item,
        item.title,
        statusText
    )
    val chapterDownloadProgress = item.downloadProgress ?: 0f
    val downloadProgressDescription = item.progressLabel?.takeIf { it.isNotBlank() }
        ?: stringResource(
            R.string.cache_chapter_progress_description,
            (chapterDownloadProgress * 100).toInt().coerceIn(0, 100)
        )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = 12.dp,
                vertical = 4.dp
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .semantics(mergeDescendants = true) {
                    contentDescription = chapterDescription
                }
        ) {
            AppText(
                text = item.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = LegadoTheme.typography.titleSmallEmphasized
            )
            AppText(
                text = statusText,
                maxLines = 1,
                style = LegadoTheme.typography.labelSmall,
                color = if (item.isError) {
                    LegadoTheme.colorScheme.error
                } else if (item.isCached) {
                    LegadoTheme.colorScheme.primary
                } else {
                    LegadoTheme.colorScheme.onSurfaceVariant
                }
            )
            if (item.isDownloading) {
                AppLinearProgressIndicator(
                    progress = item.downloadProgress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .semantics {
                            contentDescription = downloadProgressDescription
                            progressBarRangeInfo = ProgressBarRangeInfo(
                                chapterDownloadProgress,
                                0f..1f
                            )
                        }
                )
            }
        }
        if (item.inLocalToc) {
            if (item.isWaiting || item.isDownloading) {
                SmallTonalButton(
                    onClick = onStop,
                    icon = Icons.Default.Stop,
                    contentDescription = stringResource(R.string.pause_chapter_download, item.title)
                )
            } else if (item.isPaused || !item.isCached) {
                SmallTonalButton(
                    onClick = onDownload,
                    icon = Icons.Default.Download,
                    contentDescription = if (item.isPaused) {
                        stringResource(R.string.resume_chapter_download, item.title)
                    } else {
                        stringResource(R.string.download_chapter, item.title)
                    }
                )
            }
            SmallTonalButton(
                onClick = onDelete,
                icon = Icons.Default.Delete,
                contentDescription = stringResource(R.string.delete_chapter_cache, item.title)
            )
        }
    }
}

@Composable
private fun chapterStatusText(item: BookCacheChapterItem): String {
    return when (
        resolveChapterCacheStatusKey(
            isDownloading = item.isDownloading,
            isWaiting = item.isWaiting,
            isPaused = item.isPaused,
            isError = item.isError,
            isCached = item.isCached,
            hasProgressLabel = !item.progressLabel.isNullOrBlank(),
        )
    ) {
        ChapterCacheStatusKey.ProgressLabel -> item.progressLabel.orEmpty()
        ChapterCacheStatusKey.Downloading -> stringResource(R.string.downloading)
        ChapterCacheStatusKey.ErrorWaitingRetry ->
            stringResource(R.string.download_error_waiting_retry)
        ChapterCacheStatusKey.Waiting -> stringResource(R.string.wait_download)
        ChapterCacheStatusKey.Paused -> stringResource(R.string.download_paused)
        ChapterCacheStatusKey.Error -> stringResource(R.string.download_error)
        ChapterCacheStatusKey.Cached -> stringResource(R.string.download_success)
        ChapterCacheStatusKey.NotCached -> stringResource(R.string.not_cached)
    }
}

@Composable
private fun DeleteBookCacheDialog(
    item: BookCacheBookItem?,
    onConfirm: (BookCacheBookItem) -> Unit,
    onDismiss: () -> Unit,
) {
    AppAlertDialog(
        show = item != null,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.delete),
        text = stringResource(R.string.delete_book_cache_message, item?.name.orEmpty()),
        confirmText = stringResource(android.R.string.ok),
        onConfirm = { item?.let(onConfirm) },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onDismiss
    )
}

@Composable
private fun DeleteChapterCacheDialog(
    item: Pair<BookCacheBookItem, BookCacheChapterItem>?,
    onConfirm: (BookCacheBookItem, BookCacheChapterItem) -> Unit,
    onDismiss: () -> Unit,
) {
    AppAlertDialog(
        show = item != null,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.delete),
        text = stringResource(R.string.delete_chapter_cache_message, item?.second?.title.orEmpty()),
        confirmText = stringResource(android.R.string.ok),
        onConfirm = { item?.let { onConfirm(it.first, it.second) } },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onDismiss
    )
}
