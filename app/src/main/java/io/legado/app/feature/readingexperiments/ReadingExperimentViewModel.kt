package io.legado.app.feature.readingexperiments

import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.repository.ReadingExperimentRepository
import io.legado.app.domain.model.AiTaskType
import io.legado.app.domain.model.CompanionNoteDraft
import io.legado.app.domain.model.CompanionOriginalNote
import io.legado.app.domain.model.CompanionWriting
import io.legado.app.domain.model.ExperimentChapter
import io.legado.app.domain.model.ExperimentFact
import io.legado.app.domain.model.ReadingExperiment
import io.legado.app.domain.model.ReadingExperimentRequest
import io.legado.app.domain.model.StageBeat
import io.legado.app.domain.model.splitNovelStage
import io.legado.app.domain.model.stageIndexAt
import io.legado.app.domain.model.stageReturnOffset
import io.legado.app.feature.reader.core.cast.CastMarkers
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Stable
internal data class ExperimentCitation(
    val title: String,
    val paragraph: String,
    val quote: String,
)

@Stable
internal data class ExperimentPoint(val text: String, val citation: ExperimentCitation)

@Stable
internal data class RecapCard(
    val index: Int,
    val title: String,
    val available: Boolean,
    val hasPassages: Boolean,
    val points: ImmutableList<ExperimentPoint>,
    val failed: Boolean = false,
)

@Stable
internal data class StagePage(
    val index: Int,
    val count: Int,
    val text: String,
    val dialogue: Boolean,
    val speaker: String?,
    val returnOffset: Int?,
)

@Stable
internal data class ReadingExperimentUiState(
    val loading: Boolean = true,
    val unavailable: Boolean = false,
    val busy: Boolean = false,
    val missingModel: Boolean = false,
    val failed: Boolean = false,
    val chapterTitle: String = "",
    val recap: ImmutableList<RecapCard> = persistentListOf(),
    val citation: ExperimentCitation? = null,
    val selection: String = "",
    val latestMention: ExperimentCitation? = null,
    val personFacts: ImmutableList<ExperimentPoint> = persistentListOf(),
    val stagePage: StagePage? = null,
    val question: String = "",
    val answer: String = "",
    val originalNote: CompanionOriginalNote? = null,
    val draft: CompanionNoteDraft? = null,
)

internal sealed interface ExperimentIntent {
    data object GenerateRecap : ExperimentIntent
    data object RefreshModel : ExperimentIntent
    data object Cancel : ExperimentIntent
    data class Preview(val citation: ExperimentCitation?) : ExperimentIntent
    data class MoveStage(val forward: Boolean) : ExperimentIntent
    data class SetQuestion(val value: String) : ExperimentIntent
    data class Ask(val question: String) : ExperimentIntent
    data class Write(val purpose: CompanionWriting) : ExperimentIntent
}

internal class ReadingExperimentViewModel(
    private val repository: ReadingExperimentRepository,
    private val request: ReadingExperimentRequest,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(ReadingExperimentUiState())
    val state = _state.asStateFlow()
    private var content: ReadingExperimentRepository.Content? = null
    private var recapChapters: List<ExperimentChapter> = emptyList()
    private var stageBeats: List<StageBeat> = emptyList()
    private var stageSpeakers: Map<Int, String> = emptyMap()
    private var generation: Job? = null

    private val task: String?
        get() = when (request.experiment) {
            ReadingExperiment.Recap -> AiTaskType.SUMMARIZE_CHAPTER
            ReadingExperiment.Companion -> AiTaskType.CHAT
            else -> null
        }

    init {
        viewModelScope.launch {
            try {
                val input = repository.open(request)
                if (input == null) {
                    _state.value = ReadingExperimentUiState(loading = false, unavailable = true)
                    return@launch
                }
                content = input
                _state.update { it.copy(chapterTitle = input.current.title, selection = input.selection) }
                when (request.experiment) {
                    ReadingExperiment.Recap -> {
                        recapChapters = repository.recapChapters(input)
                        val cards = recapChapters.map { it.card(repository.cachedFacts(input, it)) }
                        _state.update { it.copy(recap = cards.toImmutableList()) }
                    }
                    ReadingExperiment.Character -> {
                        val person = repository.findPerson(input)
                        _state.update {
                            it.copy(
                                latestMention = person.latest?.toUi(),
                                personFacts = person.facts.map { (fact, citation) ->
                                    ExperimentPoint(fact.summary, citation.toUi())
                                }.toImmutableList(),
                            )
                        }
                    }
                    ReadingExperiment.Stage -> {
                        if (input.plainText) {
                            stageBeats = withContext(Dispatchers.Default) {
                                splitNovelStage(CastMarkers.blank(input.semanticText))
                            }
                            stageSpeakers = withContext(Dispatchers.Default) {
                                CastMarkers.findMarkers(input.semanticText).associate { it.start - 1 to it.name }
                            }
                            if (stageBeats.isNotEmpty()) showBeat(
                                stageBeats.stageIndexAt(savedState["stageOffset"] ?: request.visibleStart),
                            )
                        }
                    }
                    ReadingExperiment.Companion -> {
                        val original = repository.originalNote(input)
                        _state.update { it.copy(originalNote = original) }
                    }
                }
                val missing = task?.let { !repository.hasModel(it) } ?: false
                _state.update { it.copy(loading = false, missingModel = missing) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(loading = false, unavailable = true) }
            }
        }
    }

    fun onIntent(intent: ExperimentIntent) {
        when (intent) {
            ExperimentIntent.GenerateRecap -> generateRecap()
            ExperimentIntent.RefreshModel -> task?.let { type ->
                viewModelScope.launch {
                    val missing = !repository.hasModel(type)
                    _state.update { it.copy(missingModel = missing) }
                }
            }
            ExperimentIntent.Cancel -> generation?.cancel()
            is ExperimentIntent.Preview -> _state.update { it.copy(citation = intent.citation) }
            is ExperimentIntent.MoveStage -> {
                val index = _state.value.stagePage?.index ?: return
                val next = index + if (intent.forward) 1 else -1
                if (next in stageBeats.indices) showBeat(next)
            }
            is ExperimentIntent.SetQuestion -> _state.update { it.copy(question = intent.value) }
            is ExperimentIntent.Ask -> ask(intent.question)
            is ExperimentIntent.Write -> write(intent.purpose)
        }
    }

    private fun showBeat(index: Int) {
        val segment = stageBeats[index]
        val input = content ?: return
        val original = input.semanticText.substring(segment.start, segment.end)
        val offset = stageBeats.stageReturnOffset(request.visibleStart, index)
        savedState["stageOffset"] = offset
        _state.update {
            it.copy(stagePage = StagePage(
                index = index,
                count = stageBeats.size,
                text = CastMarkers.strip(original),
                dialogue = segment.dialogue,
                speaker = stageSpeakers[segment.dialogueStart],
                returnOffset = offset.takeUnless { it == request.visibleStart },
            ))
        }
    }

    private fun generateRecap() {
        val input = content ?: return
        launchGeneration {
            recapChapters.filter { it.passages.isNotEmpty() }.forEach { chapter ->
                if (_state.value.recap.any { it.index == chapter.index && it.points.isNotEmpty() }) return@forEach
                val card = try {
                    chapter.card(repository.generateRecap(input, chapter))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    chapter.card(emptyList()).copy(failed = true)
                }
                _state.update { state ->
                    state.copy(recap = state.recap.map { if (it.index == card.index) card else it }.toImmutableList())
                }
            }
        }
    }

    private fun ask(question: String) {
        val input = content ?: return
        if (input.selection.isBlank() || question.isBlank()) return
        launchGeneration {
            _state.update { it.copy(answer = "", draft = null) }
            val answer = repository.answer(input, question)
            _state.update { it.copy(answer = answer) }
        }
    }

    private fun write(purpose: CompanionWriting) {
        val input = content ?: return
        if (input.selection.isBlank()) return
        val snapshot = _state.value
        val original = if (purpose == CompanionWriting.Revision) snapshot.originalNote ?: return else null
        launchGeneration {
            _state.update { it.copy(answer = "", draft = null) }
            val text = repository.draft(input, purpose, snapshot.question, original)
            val draft = CompanionNoteDraft(
                text = text,
                highlight = purpose == CompanionWriting.Annotation,
                originalNote = original,
            )
            _state.update { it.copy(draft = draft) }
        }
    }

    private fun launchGeneration(work: suspend () -> Unit) {
        if (generation?.isActive == true || _state.value.missingModel) return
        generation = viewModelScope.launch {
            _state.update { it.copy(busy = true, failed = false) }
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(failed = true) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun ExperimentChapter.card(facts: List<ExperimentFact>) = RecapCard(
        index = index,
        title = title,
        available = available,
        hasPassages = passages.isNotEmpty(),
        points = facts.mapNotNull { fact ->
            val passage = passages.firstOrNull { it.id == fact.paragraphId } ?: return@mapNotNull null
            ExperimentPoint(fact.summary, ExperimentCitation(title, passage.text, fact.quote))
        }.toImmutableList(),
    )

    private fun ReadingExperimentRepository.Citation.toUi() = ExperimentCitation(title, paragraph, quote)
}
