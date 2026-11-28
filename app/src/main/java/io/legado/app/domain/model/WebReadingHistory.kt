package io.legado.app.domain.model

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

@Serializable
internal data class WebReadingHistoryCursor(
    val scope: String = "",
    val after: Long = 0,
    val checkpoint: String = "",
    val complete: Boolean = false,
) {
    fun forScope(scopeKey: String, latest: Long, rescan: Boolean): WebReadingHistoryCursor =
        if (scope != scopeKey || latest < after) WebReadingHistoryCursor(scope = scopeKey, checkpoint = checkpoint)
        else if (rescan && complete) copy(after = 0, complete = false)
        else this

    fun rewind() = WebReadingHistoryCursor(scope = scope)
}

@Serializable
internal data class WebReadingHistorySession(
    val bookId: String,
    val device: String,
    val startMs: Long,
    val endMs: Long,
    val chapter: Int,
)

internal data class WebReadingPeriod(val kind: String, val date: LocalDate, val zone: ZoneId)

@Serializable
internal data class WebReadingReport(
    val durationMs: Long,
    val readingDays: Int,
    val bookCount: Int,
    val buckets: List<Bucket>,
    val books: List<Book>,
) {
    @Serializable
    data class Bucket(val date: String, val durationMs: Long)

    @Serializable
    data class Book(val name: String, val author: String, val durationMs: Long)
}

@Serializable
internal data class WebReadingHistoryPage(
    val items: List<Entry>,
    val next: String? = null,
) {
    @Serializable
    data class Entry(
        val id: String,
        val name: String,
        val author: String,
        val origin: String,
        val startMs: Long,
        val endMs: Long,
        val chapter: Int,
    )
}
