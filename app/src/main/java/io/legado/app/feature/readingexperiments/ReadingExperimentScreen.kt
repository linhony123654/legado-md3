package io.legado.app.feature.readingexperiments

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import io.legado.app.R
import io.legado.app.domain.model.CompanionNoteDraft
import io.legado.app.domain.model.CompanionWriting
import io.legado.app.domain.model.ReadingExperiment
import io.legado.app.domain.model.ReadingExperimentRequest
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.button.PrimaryButton
import io.legado.app.ui.widget.components.button.SecondaryButton
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.progressIndicator.AppLinearProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun ReadingExperimentRouteScreen(
    request: ReadingExperimentRequest,
    isTop: Boolean,
    onBack: (Int?) -> Unit,
    onEditNote: (CompanionNoteDraft) -> Unit,
    onConfigureModel: () -> Unit,
    viewModel: ReadingExperimentViewModel = koinViewModel(parameters = { parametersOf(request) }),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val close = dropUnlessResumed { onBack(state.stagePage?.returnOffset) }
    val editNote = dropUnlessResumed {
        if (isTop && !state.busy) {
            val draft = state.draft ?: state.answer.takeIf { it.isNotBlank() }?.let { CompanionNoteDraft(it) }
            if (draft != null) onEditNote(draft)
        }
    }
    LaunchedEffect(isTop) {
        viewModel.onIntent(if (isTop) ExperimentIntent.RefreshModel else ExperimentIntent.Cancel)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.onIntent(ExperimentIntent.Cancel)
    }
    DisposableEffect(viewModel) {
        onDispose { viewModel.onIntent(ExperimentIntent.Cancel) }
    }
    BackHandler(enabled = isTop && request.experiment == ReadingExperiment.Stage, onBack = close)
    ReadingExperimentScreen(request.experiment, state, viewModel::onIntent, close, editNote, onConfigureModel)
}

@Composable
private fun ReadingExperimentScreen(
    mode: ReadingExperiment,
    state: ReadingExperimentUiState,
    onIntent: (ExperimentIntent) -> Unit,
    onBack: () -> Unit,
    onEditNote: () -> Unit,
    onConfigureModel: () -> Unit,
) {
    val title = stringResource(when (mode) {
        ReadingExperiment.Recap -> R.string.experiment_recap
        ReadingExperiment.Character -> R.string.experiment_character
        ReadingExperiment.Stage -> R.string.experiment_stage
        ReadingExperiment.Companion -> R.string.experiment_companion
    })
    AppScaffold(topBar = {
        GlassTopAppBar(title = title, navigationIcon = { TopBarNavigationButton(onClick = onBack) })
    }) { insets ->
        Box(
            Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            when {
                state.loading -> AppLinearProgressIndicator(Modifier.fillMaxWidth())
                state.unavailable -> AppText(stringResource(R.string.experiment_unavailable), Modifier.padding(24.dp))
                mode == ReadingExperiment.Stage -> {
                    val page = state.stagePage
                    if (page == null) {
                        AppText(stringResource(R.string.experiment_no_stage), Modifier.padding(24.dp))
                    } else {
                        StageContent(page, state.chapterTitle, onIntent, onBack)
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (mode) {
                        ReadingExperiment.Recap -> recapItems(state, onIntent, onConfigureModel)
                        ReadingExperiment.Character -> personItems(state, onIntent)
                        ReadingExperiment.Companion -> item {
                            CompanionContent(state, onIntent, onConfigureModel, onEditNote)
                        }
                        ReadingExperiment.Stage -> Unit
                    }
                }
            }
        }
    }

    val citation = state.citation
    AppModalBottomSheet(
        show = citation != null,
        title = citation?.title,
        onDismissRequest = { onIntent(ExperimentIntent.Preview(null)) },
    ) {
        if (citation != null) {
            val accent = LegadoTheme.colorScheme.primary
            val passage = buildAnnotatedString {
                append(citation.paragraph)
                val start = citation.paragraph.lastIndexOf(citation.quote, ignoreCase = true)
                if (start >= 0 && citation.quote.isNotEmpty()) {
                    addStyle(SpanStyle(background = accent.copy(alpha = 0.16f)), start, start + citation.quote.length)
                }
            }
            SelectionContainer {
                AppText(
                    passage,
                    Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                    style = LegadoTheme.typography.bodyLarge,
                )
            }
        }
    }
}

private fun LazyListScope.recapItems(
    state: ReadingExperimentUiState,
    onIntent: (ExperimentIntent) -> Unit,
    onConfigureModel: () -> Unit,
) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppText(stringResource(R.string.experiment_cutoff), color = LegadoTheme.colorScheme.onSurfaceVariant)
            if (state.recap.any { it.hasPassages && it.points.isEmpty() }) {
                if (state.missingModel) {
                    MissingModel(onConfigureModel)
                } else if (state.busy) {
                    GenerationProgress(onIntent)
                } else {
                    AppText(stringResource(R.string.experiment_model_notice), color = LegadoTheme.colorScheme.onSurfaceVariant)
                    PrimaryButton(
                        onClick = { onIntent(ExperimentIntent.GenerateRecap) },
                        text = stringResource(
                            if (state.recap.any { it.failed }) R.string.retry else R.string.experiment_generate,
                        ),
                    )
                }
            }
        }
    }
    items(state.recap, key = { it.index }) { card ->
        Column(
            Modifier.fillMaxWidth().background(LegadoTheme.colorScheme.surfaceContainer, RoundedCornerShape(20.dp)),
        ) {
            AppText(card.title, Modifier.padding(16.dp), style = LegadoTheme.typography.titleMedium)
            if (card.points.isEmpty()) {
                AppText(
                    stringResource(when {
                        !card.available -> R.string.experiment_uncached
                        !card.hasPassages -> R.string.experiment_no_read_part
                        card.failed -> R.string.experiment_ai_failed
                        else -> R.string.experiment_pending_recap
                    }),
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            }
            card.points.forEach { PointRow(it, onIntent) }
        }
    }
}

private fun LazyListScope.personItems(
    state: ReadingExperimentUiState,
    onIntent: (ExperimentIntent) -> Unit,
) {
    item {
        AppText(state.selection, style = LegadoTheme.typography.headlineSmall)
    }
    item {
        val mention = state.latestMention
        if (mention != null) {
            AppText(stringResource(R.string.experiment_last_mention), style = LegadoTheme.typography.titleMedium)
            PointRow(ExperimentPoint(mention.title, mention), onIntent)
        } else {
            AppText(stringResource(R.string.experiment_no_mention), color = LegadoTheme.colorScheme.onSurfaceVariant)
        }
    }
    items(state.personFacts) { point -> PointRow(point, onIntent) }
}

@Composable
private fun PointRow(point: ExperimentPoint, onIntent: (ExperimentIntent) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(
            role = Role.Button,
            onClickLabel = stringResource(R.string.experiment_original),
        ) { onIntent(ExperimentIntent.Preview(point.citation)) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AppText(point.text, style = LegadoTheme.typography.bodyLarge)
        AppText(
            point.citation.quote.ifEmpty { point.citation.paragraph },
            color = LegadoTheme.colorScheme.onSurfaceVariant,
            style = LegadoTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompanionContent(
    state: ReadingExperimentUiState,
    onIntent: (ExperimentIntent) -> Unit,
    onConfigureModel: () -> Unit,
    onEditNote: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    fun ask(question: String) {
        focusManager.clearFocus()
        onIntent(ExperimentIntent.Ask(question))
    }
    fun write(purpose: CompanionWriting) {
        focusManager.clearFocus()
        onIntent(ExperimentIntent.Write(purpose))
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppText(
            state.selection.ifBlank { stringResource(R.string.experiment_text_selection) },
            Modifier.fillMaxWidth().background(LegadoTheme.colorScheme.surfaceContainer, RoundedCornerShape(20.dp))
                .padding(16.dp),
            style = LegadoTheme.typography.bodyLarge,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.missingModel) {
            MissingModel(onConfigureModel)
        } else if (state.selection.isNotBlank()) {
            AppText(stringResource(R.string.experiment_model_notice), color = LegadoTheme.colorScheme.onSurfaceVariant)
            AppTextField(
                value = state.question,
                onValueChange = { onIntent(ExperimentIntent.SetQuestion(it)) },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.experiment_question),
                maxLines = 5,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(
                    { write(CompanionWriting.Annotation) },
                    enabled = !state.busy,
                    text = stringResource(R.string.experiment_add_annotation),
                )
                SecondaryButton(
                    { write(CompanionWriting.Note) },
                    enabled = !state.busy,
                    text = stringResource(
                        if (state.originalNote == null) R.string.experiment_write_note
                        else R.string.experiment_add_to_note,
                    ),
                )
                if (state.originalNote != null) {
                    SecondaryButton(
                        { write(CompanionWriting.Revision) },
                        enabled = !state.busy,
                        text = stringResource(R.string.experiment_update_note),
                    )
                }
            }
            if (state.originalNote != null) {
                AppText(
                    stringResource(R.string.experiment_revision_notice),
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val explain = stringResource(R.string.experiment_explain)
                val motive = stringResource(R.string.experiment_motive)
                SecondaryButton({ ask(explain) }, enabled = !state.busy, text = explain)
                SecondaryButton({ ask(motive) }, enabled = !state.busy, text = motive)
                PrimaryButton(
                    onClick = { ask(state.question) },
                    enabled = state.question.isNotBlank() && !state.busy,
                    text = stringResource(R.string.experiment_send),
                )
            }
            if (state.busy) {
                GenerationProgress(onIntent)
            }
            if (state.failed) AppText(stringResource(R.string.experiment_ai_failed))
            state.draft?.let { draft ->
                draft.originalNote?.let { original ->
                    AppText(stringResource(R.string.experiment_original_note), style = LegadoTheme.typography.titleSmall)
                    SelectionContainer {
                        AppText(original.text, style = LegadoTheme.typography.bodyMedium)
                    }
                }
                AppText(stringResource(R.string.experiment_note_draft), style = LegadoTheme.typography.titleSmall)
                SelectionContainer {
                    AppText(draft.text, style = LegadoTheme.typography.bodyLarge)
                }
                PrimaryButton(
                    onEditNote,
                    enabled = !state.busy,
                    text = stringResource(R.string.experiment_edit_note_draft),
                )
            }
            if (state.answer.isNotBlank()) {
                SelectionContainer {
                    AppText(state.answer, style = LegadoTheme.typography.bodyLarge)
                }
                SecondaryButton(
                    onEditNote,
                    enabled = !state.busy,
                    text = stringResource(R.string.experiment_save_note),
                )
            }
        }
    }
}

@Composable
private fun MissingModel(onConfigureModel: () -> Unit) {
    AppText(stringResource(R.string.experiment_no_model))
    SecondaryButton(onConfigureModel, text = stringResource(R.string.experiment_configure_ai))
}

@Composable
private fun GenerationProgress(onIntent: (ExperimentIntent) -> Unit) {
    AppLinearProgressIndicator(Modifier.fillMaxWidth())
    SecondaryButton({ onIntent(ExperimentIntent.Cancel) }, text = stringResource(R.string.cancel))
}

@Composable
private fun StageContent(
    page: StagePage,
    title: String,
    onIntent: (ExperimentIntent) -> Unit,
    onBack: () -> Unit,
) {
    val dark = LegadoTheme.isDark
    val paper = if (dark) Color(0xFF1C2524) else Color(0xFFF5EDD9)
    val ink = if (dark) Color(0xFFEDE5D1) else Color(0xFF292A24)
    val tone = if (dark) Color(0xFF8EA898) else Color(0xFF556955)
    val accent = if (dark) Color(0xFFD39D88) else Color(0xFF963F36)
    Box(Modifier.fillMaxSize().background(paper).stageLandscape(tone, accent), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppText(title, color = tone, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                key(page.index) {
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(if (page.dialogue) tone.copy(alpha = 0.12f) else paper.copy(alpha = 0.74f))
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (page.dialogue) {
                            AppText(
                                page.speaker ?: stringResource(R.string.experiment_dialogue),
                                color = accent,
                                style = LegadoTheme.typography.labelLarge,
                            )
                        }
                        AppText(
                            page.text,
                            color = ink,
                            style = LegadoTheme.typography.bodyLarge.copy(
                                fontFamily = FontFamily.Serif, fontSize = 28.sp, lineHeight = 44.sp,
                            ),
                        )
                    }
                }
            }
            AppText(
                stringResource(R.string.experiment_stage_count, page.index + 1, page.count),
                Modifier.align(Alignment.CenterHorizontally), color = ink,
            )
            val last = page.index + 1 == page.count
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SecondaryButton(
                    { onIntent(ExperimentIntent.MoveStage(false)) },
                    enabled = page.index > 0,
                    text = stringResource(R.string.experiment_stage_prev),
                )
                PrimaryButton(
                    { if (last) onBack() else onIntent(ExperimentIntent.MoveStage(true)) },
                    text = stringResource(if (last) R.string.experiment_back_to_read else R.string.experiment_stage_next),
                )
            }
        }
    }
}

private fun Modifier.stageLandscape(tone: Color, accent: Color): Modifier = drawWithCache {
    val width = size.width
    val height = size.height
    val range = Path().apply {
        moveTo(0f, height * 0.83f)
        cubicTo(width * 0.22f, height * 0.85f, width * 0.30f, height * 0.60f, width * 0.51f, height * 0.69f)
        cubicTo(width * 0.69f, height * 0.77f, width * 0.79f, height * 0.58f, width, height * 0.76f)
        lineTo(width, height)
        lineTo(0f, height)
        close()
    }
    val wash = Brush.verticalGradient(
        colors = listOf(tone.copy(alpha = 0.20f), tone.copy(alpha = 0.03f)),
        startY = height * 0.66f,
        endY = height,
    )
    onDrawBehind {
        drawCircle(accent.copy(alpha = 0.14f), radius = width.coerceAtMost(height) * 0.046f, center = Offset(width * 0.79f, height * 0.22f))
        drawPath(range, wash)
    }
}
