package io.legado.app.ui.book.read

import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.toBookProgress
import io.legado.app.data.repository.BookRepository
import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.model.ReadingProgressCheckpoint
import io.legado.app.domain.usecase.GetReadingProgressUseCase
import io.legado.app.domain.usecase.UploadReadingProgressUseCase
import io.legado.app.feature.reader.sheet.ReaderCloudProgressState
import io.legado.app.model.ReadBook
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the cloud progress sheet and the reader's manual upload action. */
class ReadingProgressSyncDelegate(
    private val scope: CoroutineScope,
    private val getReadingProgressUseCase: GetReadingProgressUseCase,
    private val uploadReadingProgressUseCase: UploadReadingProgressUseCase,
    private val bookRepository: BookRepository,
    private val onConfigured: (Boolean) -> Unit,
    private val isHistoryVisible: () -> Boolean,
    private val setHistoryVisible: (Boolean) -> Unit,
    private val showToast: (Int) -> Unit,
) {
    private val _historyState = MutableStateFlow(ReaderCloudProgressState())
    val historyState = _historyState.asStateFlow()
    private var historyJob: Job? = null
    private var statusJob: Job? = null

    fun start() {
        scope.launch {
            getReadingProgressUseCase.isConfiguredFlow.collect(onConfigured)
        }
    }

    fun overwriteProgress() {
        val book = ReadBook.book?.takeIf { ReadBook.inBookshelf } ?: return
        val snapshot = ReadBook.positionSnapshot(book).toReadingProgress()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val savedAt = uploadReadingProgressUseCase.overwrite(book.bookUrl, snapshot)
                if (savedAt != null) {
                    withContext(IO) { ReadBook.onProgressUploaded(book.copy(syncTime = savedAt)) }
                    showToast(R.string.upload_book_success)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("覆盖云端进度失败", error)
                showToast(R.string.cloud_progress_upload_error)
            }
        }
    }

    fun openHistory() {
        val book = ReadBook.book ?: return
        if (!ReadBook.inBookshelf || !getReadingProgressUseCase.isConfigured) return
        historyJob?.cancel()
        statusJob?.cancel()
        _historyState.value = ReaderCloudProgressState()
        setHistoryVisible(true)
        statusJob = scope.launch {
            getReadingProgressUseCase.observe(book.name, book.author)
                .takeWhile { isCurrentHistory(book) }
                .catch { AppLog.put("读取同步状态失败", it) }
                .collect { status -> _historyState.update { it.copy(sync = status) } }
        }
        refreshHistory()
    }

    fun refreshHistory(clear: Boolean = false, retryUpload: Boolean = false) {
        val book = ReadBook.book ?: return
        val state = _historyState.value
        if (!isCurrentHistory(book) || state.loading) return
        _historyState.value = state.copy(loading = true, errorMessage = null)
        historyJob = scope.launch {
            var cleared = false
            try {
                if (clear) {
                    withContext(IO) { uploadReadingProgressUseCase.clearHistory(book.name, book.author) }
                    cleared = true
                }
                if (retryUpload) {
                    withContext(IO) { uploadReadingProgressUseCase.flush(book.name, book.author) }
                }
                val entries = withContext(IO) { getReadingProgressUseCase.history(book.name, book.author) }
                if (isCurrentHistory(book)) {
                    _historyState.update { it.copy(entries = entries.toImmutableList(), loading = false) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("云端进度历史读写失败", error)
                if (!isCurrentHistory(book)) return@launch
                _historyState.update {
                    it.copy(
                        entries = if (cleared) state.entries.take(1).toImmutableList() else state.entries,
                        loading = false,
                        errorMessage = if (clear && !cleared) R.string.cloud_progress_clear_error
                        else R.string.cloud_progress_load_error,
                    )
                }
            }
        }
    }

    fun restoreHistory(entry: ReadingProgressCheckpoint) {
        val state = _historyState.value
        if (entry !in state.entries) return
        restorePosition(entry.progress, entry.takeIf { it == state.entries.firstOrNull() })
    }

    fun restoreLocalProgress() {
        _historyState.value.sync.recoverable?.let { restorePosition(it, null) }
    }

    private fun restorePosition(progress: ReadingProgress, cloudHead: ReadingProgressCheckpoint?) {
        val book = ReadBook.book ?: return
        val state = _historyState.value
        if (!isCurrentHistory(book) || state.loading) return
        val local = ReadBook.positionSnapshot(book).toReadingProgress()
        _historyState.value = state.copy(loading = true, errorMessage = null)
        historyJob = scope.launch {
            val target = try {
                withContext(IO) { findChapterPosition(book, progress) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("查找云端进度章节失败", error)
                null
            }
            if (!isCurrentHistory(book)) return@launch
            if (target == null || target.durChapterIndex !in 0 until ReadBook.chapterSize) {
                _historyState.update { it.copy(loading = false) }
                showToast(R.string.cloud_progress_restore_error)
                return@launch
            }
            setHistoryVisible(false)
            statusJob?.cancel()
            _historyState.value = ReaderCloudProgressState()
            ReadBook.saveReadingAnchorBeforeChapterJump(target.durChapterIndex, target.durChapterPos)
            ReadBook.setProgress(target.toBookProgress())
            cloudHead?.let {
                try {
                    withContext(IO) { getReadingProgressUseCase.acceptResume(local, it) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    AppLog.put("保存云端续读点失败", error)
                }
            }
        }
    }

    private suspend fun findChapterPosition(book: Book, progress: ReadingProgress): ReadingProgress? {
        val original = bookRepository.getChapter(book.bookUrl, progress.durChapterIndex)
        val title = progress.durChapterTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: return progress.takeIf { original != null }
        val displayTitle by lazy { ReadBook.chapterTitleFormatter(book) }
        fun matches(chapter: BookChapter) = chapter.title.trim() == title || displayTitle(chapter).trim() == title
        if (original != null && matches(original)) return progress
        return bookRepository.getChapters(book.bookUrl)
            .singleOrNull(::matches)
            ?.let { progress.copy(durChapterIndex = it.index, durChapterPos = 0) }
    }

    private fun isCurrentHistory(book: Book): Boolean =
        ReadBook.book?.bookUrl == book.bookUrl && isHistoryVisible()
}
