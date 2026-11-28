package io.legado.app.model.reader

import io.legado.app.data.entities.Book
import io.legado.app.domain.model.ReadingExperimentRequest
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalTxt
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.isWebFile
import io.legado.app.model.ReadBook

internal val Book.supportsReadingExperiments: Boolean
    get() = isLocalTxt || (
        (isOnLineTxt || !isLocal && type == 0) &&
            !isAudio && !isImage && !isVideo && !isWebFile
        )

internal fun ReadingExperimentRequest.currentInput(): ReaderChapterInput? {
    if (ReadBook.book?.bookUrl != bookUrl || ReadBook.durChapterIndex != chapterIndex) return null
    return ReadBook.readerChapterInputFor(chapterIndex)?.takeIf {
        it.book.bookUrl == bookUrl && it.chapter.url == chapterUrl && it.sourceHash == sourceHash
    }
}
