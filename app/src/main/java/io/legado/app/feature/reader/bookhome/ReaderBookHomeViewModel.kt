package io.legado.app.feature.reader.bookhome

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.BookRepository
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocalManga
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.isWebFile
import io.legado.app.utils.HtmlFormatter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Stable
internal data class ReaderBookHomeUiState(
    val loading: Boolean = true,
    val book: ReaderBookHomeBook? = null,
)

@Stable
internal data class ReaderBookHomeBook(
    val url: String,
    val name: String,
    val author: String,
    val origin: String,
    val cover: String?,
    val description: String,
    val tags: ImmutableList<String>,
    val wordCount: String?,
    val chapterCount: Int,
    val resumeChapter: String?,
    val hasProgress: Boolean,
)

internal class ReaderBookHomeViewModel(
    repository: BookRepository,
    bookUrl: String,
) : ViewModel() {
    val state = repository.flowBook(bookUrl)
        .map { book ->
            ReaderBookHomeUiState(loading = false, book = book?.takeIf { it.supportsReaderBookHome }?.toHome())
        }
        .flowOn(Dispatchers.IO)
        .catch { emit(ReaderBookHomeUiState(loading = false)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReaderBookHomeUiState())
}

internal val Book.supportsReaderBookHome: Boolean
    get() = !isAudio && !isVideo && !isImage && !isLocalManga && !isWebFile

internal fun Book.shouldOpenReaderBookHome(): Boolean =
    supportsReaderBookHome && durChapterIndex == 0 && durChapterPos == 0

private fun Book.toHome(): ReaderBookHomeBook {
    val tags = listOfNotNull(customTag, kind).flatMap { value ->
        value.split(',', '，', '、', ';', '；', '\n').map(String::trim)
    }.filter(String::isNotEmpty).distinct().take(6).toImmutableList()
    val hasProgress = durChapterIndex > 0 || durChapterPos > 0
    return ReaderBookHomeBook(
        url = bookUrl,
        name = name,
        author = author,
        origin = origin,
        cover = getDisplayCover(),
        description = HtmlFormatter.formatReadableText(getDisplayIntro()).trim(),
        tags = tags,
        wordCount = wordCount?.takeIf(String::isNotBlank),
        chapterCount = totalChapterNum,
        resumeChapter = durChapterTitle?.takeIf { hasProgress && it.isNotBlank() },
        hasProgress = hasProgress,
    )
}
