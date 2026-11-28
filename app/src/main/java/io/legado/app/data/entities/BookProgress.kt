package io.legado.app.data.entities

import io.legado.app.domain.model.ReadingProgress

data class BookProgress(
    val name: String,
    val author: String,
    val durChapterIndex: Int,
    val durChapterPos: Int,
    val durChapterTime: Long,
    val durChapterTitle: String?
) {

    constructor(book: Book) : this(
        name = book.name,
        author = book.author,
        durChapterIndex = book.durChapterIndex,
        durChapterPos = book.durChapterPos,
        durChapterTime = book.durChapterTime,
        durChapterTitle = book.durChapterTitle
    )

    fun toReadingProgress() = ReadingProgress(
        name, author, durChapterIndex, durChapterPos, durChapterTime, durChapterTitle,
    )
}

internal fun ReadingProgress.toBookProgress() = BookProgress(
    name, author, durChapterIndex, durChapterPos, durChapterTime, durChapterTitle,
)
