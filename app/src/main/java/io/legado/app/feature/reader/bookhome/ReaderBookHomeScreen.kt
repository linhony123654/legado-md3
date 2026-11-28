package io.legado.app.feature.reader.bookhome

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.button.PrimaryButton
import io.legado.app.ui.widget.components.button.SecondaryButton
import io.legado.app.ui.widget.components.image.cover.CoilBookCover
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun ReaderBookHomeRoute(
    bookUrl: String,
    fromReader: Boolean,
    onBack: () -> Unit,
    onRead: (Boolean) -> Unit,
    viewModel: ReaderBookHomeViewModel = koinViewModel(parameters = { parametersOf(bookUrl) }),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val start = dropUnlessResumed { onRead(false) }
    val listen = dropUnlessResumed { onRead(true) }
    ReaderBookHomeScreen(state, fromReader, dropUnlessResumed(block = onBack), start, listen)
}

@Composable
private fun ReaderBookHomeScreen(
    state: ReaderBookHomeUiState,
    fromReader: Boolean,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onListen: () -> Unit,
) {
    val book = state.book
    val colors = LegadoTheme.colorScheme
    val readLabel = stringResource(if (book?.hasProgress == true || fromReader) R.string.continue_read else R.string.start_read)
    val startReading by rememberUpdatedState(onStart)
    AppScaffold(
        topBar = {
            GlassTopAppBar(
                title = stringResource(R.string.reader_book_home),
                navigationIcon = { TopBarNavigationButton(onClick = onBack) },
                actions = {
                    if (book != null) TopBarActionButton(
                        onClick = onListen,
                        imageVector = Icons.Outlined.Headphones,
                        contentDescription = stringResource(R.string.read_aloud),
                    )
                },
            )
        },
        bottomBar = if (book == null) null else {
            {
                Column(
                    Modifier.fillMaxWidth().background(colors.surface)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PrimaryButton(
                        onClick = onStart,
                        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                        text = readLabel,
                    )
                    AppText(
                        stringResource(R.string.reader_book_home_swipe),
                        style = LegadoTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        },
    ) { insets ->
        Box(
            Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
            contentAlignment = if (book == null) Alignment.Center else Alignment.TopCenter,
        ) {
            when {
                state.loading -> AppCircularProgressIndicator()
                book == null -> AppText(stringResource(R.string.no_book))
                else -> LazyColumn(
                    Modifier.widthIn(max = 600.dp).fillMaxSize().pointerInput(book.url) {
                        var distance = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { distance = 0f },
                            onDragEnd = { if (distance < -72.dp.toPx()) startReading() },
                            onHorizontalDrag = { _, amount -> distance += amount },
                        )
                    },
                    contentPadding = PaddingValues(start = 22.dp, top = 18.dp, end = 22.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    item { ReaderBookHomeCover(book) }
                    if (book.tags.isNotEmpty()) item {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            book.tags.forEach { tag ->
                                AppText(
                                    tag,
                                    Modifier.clip(RoundedCornerShape(10.dp))
                                        .background(colors.secondaryContainer)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = LegadoTheme.typography.labelMedium,
                                    color = colors.onSecondaryContainer,
                                )
                            }
                        }
                    }
                    if (book.description.isNotEmpty()) item {
                        ReaderBookHomeDescription(book)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderBookHomeCover(book: ReaderBookHomeBook) {
    val colors = LegadoTheme.colorScheme
    val metadata = listOfNotNull(
        book.author.takeIf(String::isNotBlank),
        book.wordCount,
        book.chapterCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.reader_book_home_chapters, it, it) },
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.verticalGradient(listOf(colors.secondaryContainer, colors.surfaceContainerLow)))
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CoilBookCover(
            name = book.name,
            author = book.author,
            path = book.cover,
            sourceOrigin = book.origin,
            bookUrl = book.url,
            preferCache = true,
            radius = 12.dp,
            modifier = Modifier.width(144.dp),
        )
        AppText(
            book.name,
            textAlign = TextAlign.Center,
            style = LegadoTheme.typography.headlineSmall,
            color = colors.onSurface,
        )
        if (metadata.isNotEmpty()) AppText(
            metadata.joinToString(" · "),
            textAlign = TextAlign.Center,
            style = LegadoTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        book.resumeChapter?.let { chapter ->
            AppText(
                stringResource(R.string.reader_book_home_resume_chapter, chapter),
                textAlign = TextAlign.Center,
                style = LegadoTheme.typography.labelLarge,
                color = colors.primary,
            )
        }
    }
}

@Composable
private fun ReaderBookHomeDescription(book: ReaderBookHomeBook) {
    var expanded by rememberSaveable(book.url) { mutableStateOf(false) }
    var clipped by remember(book.description) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppText(stringResource(R.string.book_intro), style = LegadoTheme.typography.titleMedium)
        AppText(
            book.description,
            maxLines = if (expanded) Int.MAX_VALUE else 6,
            overflow = TextOverflow.Ellipsis,
            style = LegadoTheme.typography.bodyLarge,
            onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow },
        )
        if (clipped || expanded) SecondaryButton(
            onClick = { expanded = !expanded },
            text = stringResource(if (expanded) R.string.reader_book_home_collapse else R.string.reader_book_home_expand),
        )
    }
}
