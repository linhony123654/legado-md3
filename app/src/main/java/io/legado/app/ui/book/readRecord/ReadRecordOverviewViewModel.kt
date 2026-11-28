package io.legado.app.ui.book.readRecord

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.data.repository.WebReadingViewFailure
import io.legado.app.data.repository.WebReadingViewProblem
import io.legado.app.data.repository.WebShelfRepository
import io.legado.app.domain.model.WebReadingHistoryPage
import io.legado.app.domain.model.WebReadingPeriod
import io.legado.app.domain.usecase.readRecord.GetReadRecordOverviewUseCase
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

@Stable
data class ReadRecordOverviewUiState(
    val period: ReadPeriod = ReadPeriod.DAY,
    val referenceDate: LocalDate = LocalDate.now(),
    val totalTime: Long = 0,
    val readingDays: Int = 0,
    val totalBooks: Int = 0,
    val finishedBooks: Int = 0,
    val readingBooks: Int = 0,
    val dailyTimeData: List<Pair<LocalDate, Long>> = emptyList(),
    val topBooks: List<ReadBookRanking> = emptyList(),
    val dailyTopBook: Map<LocalDate, Pair<String, String>> = emptyMap(),
    val allReadTimes: Map<LocalDate, Long> = emptyMap(),
    val allReadCounts: Map<LocalDate, Int> = emptyMap(),
    val periodContributors: Set<Pair<String, String>> = emptySet(),
    val heatmapContributors: Set<Pair<String, String>> = emptySet(),
)

@Stable
data class ReadBookRanking(
    val bookName: String,
    val bookAuthor: String,
    val readTime: Long,
)

enum class ReadPeriod {
    DAY, WEEK, MONTH, YEAR, ALL
}

@Stable
internal sealed interface SharedReadingState {
    data object Loading : SharedReadingState

    @Stable
    data class Failed(val problem: WebReadingViewProblem) : SharedReadingState

    @Stable
    data class Ready(
        val period: WebReadingPeriod,
        val totalTime: Long,
        val readingDays: Int,
        val bookCount: Int,
        val buckets: ImmutableList<Pair<LocalDate, Long>>,
        val books: ImmutableList<ReadBookRanking>,
        val sessions: PersistentList<SharedReadingSession>,
        val next: String?,
        val loadingPage: Boolean = false,
        val pageFailed: Boolean = false,
    ) : SharedReadingState
}

@Stable
internal data class SharedReadingSession(
    val id: String,
    val name: String,
    val author: String,
    val origin: String,
    val startMs: Long,
    val endMs: Long,
    val chapter: Int,
)

internal class ReadRecordOverviewViewModel(
    private val repository: ReadRecordRepository,
    private val bookRepository: BookRepository,
    private val getReadRecordOverviewUseCase: GetReadRecordOverviewUseCase,
    private val webShelf: WebShelfRepository,
) : ViewModel() {

    private val _period = MutableStateFlow(ReadPeriod.DAY)
    private val _referenceDate = MutableStateFlow(LocalDate.now())
    private val _sharedReading = MutableStateFlow<SharedReadingState?>(null)
    val sharedReading = _sharedReading.asStateFlow()
    private var sharedRequest: Job? = null

    val sharedReadingAddress = webShelf.status.map { it.sharedReadingAddress }.stateIn(
        viewModelScope, SharingStarted.Eagerly, webShelf.status.value.sharedReadingAddress,
    )

    init {
        viewModelScope.launch {
            sharedReadingAddress.collect { address ->
                if (_sharedReading.value != null) {
                    if (address == null) showLocalReading() else refreshSharedReading()
                }
            }
        }
    }

    val uiState: StateFlow<ReadRecordOverviewUiState> = combine(
        _period,
        _referenceDate,
        repository.getAllRecordDetails(""),
        repository.getLatestReadRecords(""),
        bookRepository.getAllBooks()
    ) { period, refDate, details, latestRecords, allBooks ->
        getReadRecordOverviewUseCase(period, refDate, details, latestRecords, allBooks)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ReadRecordOverviewUiState()
    )

    fun onIntent(intent: ReadRecordOverviewIntent) {
        when (intent) {
            is ReadRecordOverviewIntent.SetPeriod -> setPeriod(intent.period)
            ReadRecordOverviewIntent.NextDate -> nextDate()
            ReadRecordOverviewIntent.PreviousDate -> prevDate()
            ReadRecordOverviewIntent.ShowSharedReading -> loadSharedReading()
            ReadRecordOverviewIntent.ShowLocalReading -> showLocalReading()
            ReadRecordOverviewIntent.RefreshSharedReading -> refreshSharedReading()
            ReadRecordOverviewIntent.LoadMoreSharedSessions -> loadMoreSharedSessions()
        }
    }

    fun setPeriod(period: ReadPeriod) {
        if (_period.value == period) return
        _period.value = period
        refreshSharedReading()
    }

    fun nextDate() {
        val current = _referenceDate.value
        _referenceDate.value = when (_period.value) {
            ReadPeriod.DAY -> current.plusDays(1)
            ReadPeriod.WEEK -> current.plusWeeks(1)
            ReadPeriod.MONTH -> current.plusMonths(1)
            ReadPeriod.YEAR -> current.plusYears(1)
            ReadPeriod.ALL -> current
        }
        refreshSharedReading()
    }

    fun prevDate() {
        val current = _referenceDate.value
        _referenceDate.value = when (_period.value) {
            ReadPeriod.DAY -> current.minusDays(1)
            ReadPeriod.WEEK -> current.minusWeeks(1)
            ReadPeriod.MONTH -> current.minusMonths(1)
            ReadPeriod.YEAR -> current.minusYears(1)
            ReadPeriod.ALL -> current
        }
        refreshSharedReading()
    }

    private fun showLocalReading() {
        sharedRequest?.cancel()
        _sharedReading.value = null
    }

    private fun refreshSharedReading() {
        if (_sharedReading.value != null) loadSharedReading()
    }

    private fun loadSharedReading() {
        if (webShelf.status.value.sharedReadingAddress == null) return showLocalReading()
        sharedRequest?.cancel()
        val localZone = ZoneId.systemDefault()
        val zone = localZone.takeIf { it.id in ZoneId.getAvailableZoneIds() } ?: ZoneId.of("UTC")
        val period = WebReadingPeriod(_period.value.name.lowercase(), _referenceDate.value, zone)
        _sharedReading.value = SharedReadingState.Loading
        sharedRequest = viewModelScope.launch {
            try {
                val (result, page) = webShelf.sharedReadingOverview(period)
                ensureActive()
                _sharedReading.value = SharedReadingState.Ready(
                    period, result.durationMs, result.readingDays, result.bookCount,
                    result.buckets.map { LocalDate.parse(it.date) to it.durationMs }.toPersistentList(),
                    result.books.map { ReadBookRanking(it.name, it.author, it.durationMs) }.toPersistentList(),
                    page.items.map { it.toSharedSession() }.toPersistentList(), page.next,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                _sharedReading.value = SharedReadingState.Failed(failure.readingProblem())
            }
        }
    }

    private fun loadMoreSharedSessions() {
        val current = _sharedReading.value as? SharedReadingState.Ready ?: return
        val next = current.next ?: return
        if (current.loadingPage) return
        _sharedReading.value = current.copy(loadingPage = true, pageFailed = false)
        sharedRequest = viewModelScope.launch {
            try {
                val page = webShelf.sharedReadingHistory(current.period, next)
                ensureActive()
                val known = current.sessions.mapTo(hashSetOf()) { it.id }
                val added = page.items.filter { known.add(it.id) }.map { it.toSharedSession() }
                _sharedReading.value = current.copy(sessions = current.sessions.addingAll(added), next = page.next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                val problem = failure.readingProblem()
                _sharedReading.value = if (problem == WebReadingViewProblem.Unavailable) {
                    current.copy(loadingPage = false, pageFailed = true)
                } else {
                    SharedReadingState.Failed(problem)
                }
            }
        }
    }

    private fun WebReadingHistoryPage.Entry.toSharedSession() =
        SharedReadingSession(id, name, author, origin, startMs, endMs, chapter)

    private fun Exception.readingProblem() = (this as? WebReadingViewFailure)?.problem ?: WebReadingViewProblem.Unavailable

    suspend fun getBookCover(name: String, author: String) = bookRepository.getBookCoverByNameAndAuthor(name, author)
}

sealed interface ReadRecordOverviewIntent {
    data class SetPeriod(val period: ReadPeriod) : ReadRecordOverviewIntent
    data object NextDate : ReadRecordOverviewIntent
    data object PreviousDate : ReadRecordOverviewIntent
    data object ShowSharedReading : ReadRecordOverviewIntent
    data object ShowLocalReading : ReadRecordOverviewIntent
    data object RefreshSharedReading : ReadRecordOverviewIntent
    data object LoadMoreSharedSessions : ReadRecordOverviewIntent
}
