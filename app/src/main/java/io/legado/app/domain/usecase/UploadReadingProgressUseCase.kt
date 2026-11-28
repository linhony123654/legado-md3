package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.ReadingProgressGateway
import io.legado.app.domain.model.ReadingProgress

class UploadReadingProgressUseCase(
    private val readingProgressGateway: ReadingProgressGateway
) {

    suspend fun execute(progress: ReadingProgress): Long? {
        return readingProgressGateway.uploadProgress(progress)
    }

    suspend fun clearHistory(name: String, author: String) =
        readingProgressGateway.clearHistory(name, author)

    suspend fun flush(name: String, author: String) = readingProgressGateway.flush(name, author)

    suspend fun overwrite(bookUrl: String, progress: ReadingProgress) =
        readingProgressGateway.overwrite(bookUrl, progress)
}
