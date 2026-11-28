package io.legado.app.data.repository

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import io.legado.app.domain.gateway.PrivateAccessGateway
import io.legado.app.domain.gateway.PrivateContentGateway
import kotlinx.coroutines.flow.first
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.entities.AiArtifact
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.gateway.AiArtifactGateway
import io.legado.app.domain.gateway.AiProfileGateway
import io.legado.app.domain.gateway.BookKnowledgeGateway
import io.legado.app.domain.gateway.LabSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.AiTaskType
import io.legado.app.domain.model.CompanionOriginalNote
import io.legado.app.domain.model.CompanionWriting
import io.legado.app.domain.model.ExperimentChapter
import io.legado.app.domain.model.ExperimentFact
import io.legado.app.domain.model.ExperimentPassage
import io.legado.app.domain.model.ReadingExperimentRequest
import io.legado.app.domain.usecase.ReadingExperimentGeneration
import io.legado.app.domain.usecase.SaveMarkingUseCase
import io.legado.app.domain.usecase.accepts
import io.legado.app.feature.reader.core.cast.CastMarkers
import io.legado.app.feature.reader.core.semantic.ReaderSemanticLocation
import io.legado.app.feature.reader.core.semantic.SemanticRange
import io.legado.app.feature.reader.core.source.ReaderChapterSource
import io.legado.app.feature.reader.core.source.ReaderChapterSourceParser
import io.legado.app.feature.reader.core.source.ReaderChapterSourceBlock
import io.legado.app.feature.reader.platform.AndroidReaderHtmlSemanticTextResolver
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.model.reader.currentInput
import io.legado.app.model.reader.supportsReadingExperiments
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal class ReadingExperimentRepository(
    private val chapters: BookChapterDao,
    private val knowledge: BookKnowledgeGateway,
    private val profiles: AiProfileGateway,
    private val artifacts: AiArtifactGateway,
    private val generation: ReadingExperimentGeneration,
    private val settings: LabSettingsGateway,
    private val readSettings: ReadSettingsGateway,
    private val privacy: PrivateContentGateway,
    private val access: PrivateAccessGateway,
    private val markings: SaveMarkingUseCase,
) {
    data class Content(
        val book: Book,
        val request: ReadingExperimentRequest,
        val current: ExperimentChapter,
        val semanticText: String,
        val selection: String,
        val plainText: Boolean,
    )

    data class Citation(val title: String, val paragraph: String, val quote: String = "")
    data class Person(val latest: Citation?, val facts: List<Pair<ExperimentFact, Citation>>)

    suspend fun open(request: ReadingExperimentRequest): Content? = withContext(Dispatchers.Default) {
        if (!canRead(request)) return@withContext null
        val input = request.currentInput()?.takeIf { it.book.supportsReadingExperiments }
            ?: return@withContext null
        val text = input.source.semanticContent
        val selection = if (request.selectionStart != null && request.selectionEnd != null) {
            val range = SemanticRange(request.selectionStart, request.selectionEnd)
            if (!ReaderSemanticLocation.validateRange(text, range)) return@withContext null
            readableText(text.substring(range.start, range.endExclusive))
        } else ""
        Content(
            book = input.book,
            request = request,
            current = input.chapter.snapshot(input.source, input.displayTitle),
            semanticText = text,
            selection = selection,
            plainText = '\uFFFC' !in text && input.source.blocks.none { it is ReaderChapterSourceBlock.Html },
        )
    }

    suspend fun recapChapters(content: Content): List<ExperimentChapter> = withContext(Dispatchers.IO) {
        val previous = chapters.getPreviousContentChapters(content.book.bookUrl, content.request.chapterIndex, limit = 3)
        val recap = previous.asReversed().map { chapter ->
            ensureActive()
            loadChapter(content.book, chapter)
        }
        recap + content.current.before(content.request.visibleStart)
    }

    suspend fun cachedFacts(content: Content, chapter: ExperimentChapter): List<ExperimentFact> {
        if (chapter.passages.isEmpty()) return emptyList()
        return artifacts.getArtifactsByContentHash(
            content.book.bookUrl, chapter.index, RECAP_TYPE, chapter.cacheKey(),
        ).asSequence()
            .filter { it.status == AiArtifact.STATUS_SUCCESS && it.promptHash == RECAP_FORMAT }
            .mapNotNull { record ->
                record.output?.let { runCatching { Json.decodeFromString<List<ExperimentFact>>(it) }.getOrNull() }
            }.map { facts -> facts.filter { chapter.accepts(it) } }
            .firstOrNull { it.isNotEmpty() }.orEmpty()
    }

    suspend fun hasModel(task: String): Boolean = profiles.getTaskPreset(task) != null

    suspend fun generateRecap(content: Content, chapter: ExperimentChapter): List<ExperimentFact> =
        withContext(Dispatchers.IO) {
            check(canRead(content.request))
            val preset = checkNotNull(profiles.getTaskPreset(AiTaskType.SUMMARIZE_CHAPTER))
            val facts = generation.recap(preset, chapter) { check(canRead(content.request)) }
            ensureActive()
            val key = chapter.cacheKey()
            artifacts.upsertArtifact(
                AiArtifact(
                    id = "${content.book.bookUrl}:${chapter.index}:$RECAP_TYPE:$key:${preset.model.id}",
                    taskType = RECAP_TYPE,
                    bookUrl = content.book.bookUrl,
                    chapterIndex = chapter.index,
                    contentHash = key,
                    promptHash = RECAP_FORMAT,
                    modelProfileId = preset.model.id,
                    status = AiArtifact.STATUS_SUCCESS,
                    output = Json.encodeToString(facts),
                ),
            )
            facts
        }

    suspend fun answer(content: Content, question: String): String = withContext(Dispatchers.IO) {
        check(canRead(content.request))
        generation.answer(
            checkNotNull(profiles.getTaskPreset(AiTaskType.CHAT)),
            content.selection,
            content.priorParagraph(),
            question,
        )
    }

    suspend fun originalNote(content: Content): CompanionOriginalNote? {
        val start = content.request.selectionStart ?: return null
        val end = content.request.selectionEnd ?: return null
        if (content.selection.isBlank() || !canRead(content.request)) return null
        val marking = markings.find(
            bookName = content.book.name,
            bookAuthor = content.book.author,
            chapterIndex = content.request.chapterIndex,
            chapterPosition = start,
            selectedText = content.semanticText.substring(start, end),
        ) ?: return null
        if (marking.note.isBlank() || !canReadBook(marking.bookUrl)) return null
        return CompanionOriginalNote(marking.id, marking.note, marking.updatedAt)
    }

    suspend fun draft(
        content: Content,
        writing: CompanionWriting,
        guidance: String,
        original: CompanionOriginalNote?,
    ): String = withContext(Dispatchers.IO) {
        if (writing == CompanionWriting.Revision) {
            check(original != null && originalNote(content) == original)
        }
        check(canRead(content.request))
        generation.draft(
            checkNotNull(profiles.getTaskPreset(AiTaskType.CHAT)),
            writing,
            content.selection,
            content.priorParagraph(),
            guidance,
            original?.text,
        )
    }

    private fun Content.priorParagraph(): String {
        val start = checkNotNull(request.selectionStart)
        return current.passages.lastOrNull { it.end <= start }?.text.orEmpty()
    }

    suspend fun findPerson(content: Content): Person = withContext(Dispatchers.IO) {
        val name = content.selection.trim()
        if (name.isBlank()) return@withContext Person(null, emptyList())
        val profile = knowledge.searchCharacterProfiles(content.book.bookUrl, name).firstOrNull { candidate ->
            candidate.name.equals(name, ignoreCase = true) ||
                runCatching { Json.decodeFromString<List<String>>(candidate.aliasesJson) }.getOrDefault(emptyList())
                    .any { it.equals(name, ignoreCase = true) }
        }
        val cutoff = maxOf(content.request.visibleStart, checkNotNull(content.request.selectionEnd))
        val previous = chapters.getPreviousContentChapters(content.book.bookUrl, content.request.chapterIndex)
        val priorByIndex = previous.associateBy { it.index }
        val related = profile?.let { knowledge.getCharacterRelations(content.book.bookUrl, it.id) }.orEmpty()
        val artifactChapters = artifacts.observeBookArtifacts(content.book.bookUrl, RECAP_TYPE).first()
            .filter { it.status == AiArtifact.STATUS_SUCCESS && it.promptHash == RECAP_FORMAT }
            .mapNotNull { it.chapterIndex }.toSet()
        val evidenceChapters = (artifactChapters + related.mapNotNull { it.chapterIndex })
            .mapNotNull { index ->
                ensureActive()
                when (index) {
                    content.request.chapterIndex -> content.current.before(cutoff)
                    else -> priorByIndex[index]?.let { loadChapter(content.book, it) }
                }
            }.associateBy { it.index }
        val facts = evidenceChapters.values.flatMap { chapter ->
            cachedFacts(content, chapter).filter { fact ->
                fact.kind != "event" && (fact.name.equals(name, ignoreCase = true) ||
                    fact.otherName.equals(name, ignoreCase = true))
            }.map { fact ->
                val passage = chapter.passages.first { it.id == fact.paragraphId }
                fact to Citation(chapter.title, passage.text, fact.quote)
            }
        }.toMutableList()

        // Legacy records use free-form evidence. Only unambiguous quotes tied to a chapter
        // and containing both names are eligible for the in-reader card.
        if (profile != null) {
            for (relation in related) {
                val chapter = evidenceChapters[relation.chapterIndex] ?: continue
                val otherId = if (relation.fromCharacterId == profile.id) relation.toCharacterId else relation.fromCharacterId
                val other = knowledge.getCharacterProfile(content.book.bookUrl, otherId)?.name
                    ?.takeIf { it.isNotBlank() } ?: continue
                for (quote in evidenceQuotes(relation.evidenceJson)) {
                    if (quote.isBlank() || name !in quote || other !in quote) continue
                    val passage = chapter.passages.singleOrNull { quote in it.text } ?: continue
                    val caption = relation.relationType.takeIf { it.isNotBlank() && it in quote } ?: quote
                    facts.add(
                        ExperimentFact(passage.id, quote, caption, "relationship", name, other) to
                            Citation(chapter.title, passage.text, quote),
                    )
                    break
                }
            }
            val candidates = (listOf(profile.name) +
                runCatching { Json.decodeFromString<List<String>>(profile.aliasesJson) }.getOrDefault(emptyList()))
                .filter { it.isNotBlank() && !it.equals(name, ignoreCase = true) }.distinct()
            val recent = listOf(content.current.before(cutoff)) + previous.take(3).map { chapter ->
                evidenceChapters[chapter.index] ?: loadChapter(content.book, chapter)
            }
            for (alternate in candidates) {
                val explicit = explicitAlias(name, alternate)
                val match = recent.firstNotNullOfOrNull { chapter ->
                    chapter.passages.firstNotNullOfOrNull { passage ->
                        explicit.find(passage.text)?.value?.let { quote ->
                            ExperimentFact(passage.id, quote, quote, "alias", name, alternate) to
                                Citation(chapter.title, passage.text, quote)
                        }
                    }
                }
                if (match != null) facts.add(match)
            }
        }

        val names = (listOf(name) + facts.map { it.first }.filter { it.kind == "alias" }.map {
            if (it.name.equals(name, ignoreCase = true)) it.otherName else it.name
        }).distinct()
        fun mention(title: String, paragraph: String): Citation? {
            val match = names.maxByOrNull { paragraph.lastIndexOf(it, ignoreCase = true) } ?: return null
            return paragraph.takeIf { it.contains(match, ignoreCase = true) }?.let { Citation(title, it, match) }
        }
        val selectionStart = checkNotNull(content.request.selectionStart)
        val earlierInChapter = content.current.passages.asReversed().firstNotNullOfOrNull { paragraph ->
            val end = minOf(paragraph.end, selectionStart)
            if (end <= paragraph.start) return@firstNotNullOfOrNull null
            mention(content.current.title, readableText(content.semanticText.substring(paragraph.start, end)))
        }
        val latest = earlierInChapter ?: previous.take(MAX_CHARACTER_LOOKUP_CHAPTERS).firstNotNullOfOrNull { chapter ->
            ensureActive()
            val snapshot = evidenceChapters[chapter.index] ?: loadChapter(content.book, chapter)
            snapshot.passages.asReversed().firstNotNullOfOrNull { mention(snapshot.title, it.text) }
        }
        Person(latest, facts.distinctBy { it.first.summary })
    }

    private fun evidenceQuotes(json: String): List<String> {
        val items = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return emptyList()
        return items.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull
                is JsonObject -> (item["quote"] as? JsonPrimitive)?.contentOrNull
                else -> null
            }
        }
    }

    private fun explicitAlias(name: String, alternate: String): Regex {
        val a = Regex.escape(name)
        val b = Regex.escape(alternate)
        val linker = """[\s，,]*(?:又名|原名|也叫|别名|化名|亦称|also known as|aka)[\s：:]*"""
        return Regex("(?:$a$linker$b|$b$linker$a)", RegexOption.IGNORE_CASE)
    }

    private suspend fun canRead(request: ReadingExperimentRequest): Boolean {
        if (request.currentInput() == null || !settings.currentSettings.allows(request.experiment)) return false
        return canReadBook(request.bookUrl)
    }

    private suspend fun canReadBook(bookUrl: String): Boolean {
        if (!access.settings.first().verifyOnOpenBook) return true
        val facts = privacy.factsOf(bookUrl)
        return !facts.isPrivate || access.state.first().isTargetGranted(bookUrl, facts.groupMask)
    }

    private fun loadChapter(book: Book, chapter: BookChapter): ExperimentChapter {
        val raw = BookHelp.getContent(book, chapter)
            ?: return ExperimentChapter(chapter.index, chapter.url, chapter.title, emptyList(), available = false)
        val processed = ContentProcessor.get(book.name, book.origin)
            .getContent(book, chapter, raw, includeTitle = false, paragraphIndent = null, includePresentation = true)
        val source = ReaderChapterSourceParser.parse(
            chapterIndex = chapter.index,
            title = chapter.title,
            paragraphs = processed.textList,
            includeTitle = false,
            adaptSpecialStyle = readSettings.currentSettings.adaptSpecialStyle,
            htmlSemanticTextResolver = AndroidReaderHtmlSemanticTextResolver,
            localPresentation = processed.presentation,
        )
        return chapter.snapshot(source, chapter.title)
    }

    private fun BookChapter.snapshot(source: ReaderChapterSource, displayTitle: String): ExperimentChapter {
        val text = source.semanticContent
        val passages = source.paragraphs.mapNotNull { paragraph ->
            val passage = readableText(text.substring(paragraph.start, paragraph.endExclusive))
            passage.takeIf { it.isNotEmpty() }?.let {
                ExperimentPassage(paragraph.ordinal, paragraph.start, paragraph.endExclusive, it)
            }
        }
        // Use the visible text for persistent identity so a speech-cast presentation toggle
        // does not invalidate a recap of the exact same paragraphs.
        return ExperimentChapter(
            index, url, displayTitle, passages, revision = MD5Utils.md5Encode(readableText(text)),
        )
    }

    private fun ExperimentChapter.cacheKey(): String = MD5Utils.md5Encode(
        "$url\n$revision\n${Json.encodeToString(passages.map { it.id to it.text })}",
    )

    private companion object {
        const val RECAP_TYPE = "reading_recap"
        const val RECAP_FORMAT = "reading-recap-v1"
        const val MAX_CHARACTER_LOOKUP_CHAPTERS = 30

        fun readableText(text: String): String = CastMarkers.strip(text).replace('\uFFFC', ' ').trim()
    }
}
