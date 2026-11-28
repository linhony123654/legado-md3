package io.legado.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ReadingExperiment {
    Recap, Character, Stage, Companion
}

/** Small navigation key. The reader retains the chapter text in its active session. */
@Serializable
data class ReadingExperimentRequest(
    val experiment: ReadingExperiment,
    val bookUrl: String,
    val chapterIndex: Int,
    val chapterUrl: String,
    val sourceHash: Int,
    val visibleStart: Int,
    val progressAtEntry: Int,
    val selectionStart: Int? = null,
    val selectionEnd: Int? = null,
)

internal enum class CompanionWriting {
    Annotation, Note, Revision
}

data class CompanionOriginalNote(val id: String, val text: String, val updatedAt: Long)

/** Passed back to the reader in memory for review in the marking editor. */
data class CompanionNoteDraft(
    val text: String,
    val highlight: Boolean = false,
    val originalNote: CompanionOriginalNote? = null,
)

internal data class ExperimentPassage(
    val id: Int,
    val start: Int,
    val end: Int,
    val text: String,
)

internal data class ExperimentChapter(
    val index: Int,
    val url: String,
    val title: String,
    val passages: List<ExperimentPassage>,
    val available: Boolean = true,
    val revision: String = "",
) {
    fun before(end: Int): ExperimentChapter = copy(passages = passages.filter { it.end <= end })

    fun hasEvidence(id: Int, quote: String): Boolean =
        quote.isNotBlank() && passages.any { it.id == id && it.text.contains(quote) }
}

@Serializable
internal data class ExperimentFact(
    val paragraphId: Int,
    val quote: String,
    val summary: String,
    val kind: String = "event",
    val name: String = "",
    val otherName: String = "",
)

internal data class StageBeat(val start: Int, val end: Int, val dialogueStart: Int?) {
    val dialogue: Boolean get() = dialogueStart != null
}

private const val openingQuotes = "“「『‘"
private const val closingQuotes = "”」』’"
private const val sentenceStops = "。！？!?"

/** Punctuation and gaps keep their original UTF-16 coordinates. */
internal fun splitNovelStage(text: String): List<StageBeat> = buildList {
    var start = 0
    var cursor = 0
    var dialogueStart: Int? = null
    val expectedClosers = ArrayDeque<Char>()

    fun emit(end: Int) {
        while (start < end && text[start].isWhitespace()) start++
        var contentEnd = end
        while (contentEnd > start && text[contentEnd - 1].isWhitespace()) contentEnd--
        if (start < contentEnd) add(StageBeat(start, contentEnd, dialogueStart))
        start = end
    }

    while (cursor < text.length) {
        val character = text[cursor]
        val openingQuote = openingQuotes.indexOf(character)
        when {
            character == expectedClosers.lastOrNull() -> {
                expectedClosers.removeLast()
                cursor++
                if (expectedClosers.isEmpty()) {
                    while (cursor < text.length && (text[cursor] in sentenceStops || text[cursor] == '.')) cursor++
                    emit(cursor)
                    dialogueStart = null
                }
            }
            openingQuote >= 0 || character == '"' -> {
                if (expectedClosers.isEmpty()) {
                    emit(cursor)
                    dialogueStart = cursor
                }
                expectedClosers.addLast(if (openingQuote >= 0) closingQuotes[openingQuote] else '"')
                cursor++
            }
            else -> {
                cursor++
                val next = text.getOrNull(cursor)
                val periodEndsSentence = character == '.' && (next == null || next.isWhitespace() || next in closingQuotes || next == '"')
                if (character == '\n' || character in sentenceStops || periodEndsSentence) {
                    while (cursor < text.length && text[cursor] in sentenceStops) cursor++
                    if (expectedClosers.isEmpty() || text.getOrNull(cursor) != expectedClosers.last()) emit(cursor)
                }
            }
        }
    }
    emit(text.length)
}

internal fun List<StageBeat>.stageIndexAt(offset: Int): Int =
    indexOfLast { it.start <= offset }.coerceAtLeast(0)

internal fun List<StageBeat>.stageReturnOffset(entryOffset: Int, currentIndex: Int): Int =
    if (currentIndex == stageIndexAt(entryOffset)) entryOffset else this[currentIndex].start
