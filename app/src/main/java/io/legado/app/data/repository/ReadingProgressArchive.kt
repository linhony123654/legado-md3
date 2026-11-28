package io.legado.app.data.repository

import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.model.ReadingProgressCheckpoint
import io.legado.app.domain.model.samePositionAs
import io.legado.app.lib.cloud.CloudStorageBackend
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import java.io.IOException

internal class ReadingProgressArchive(
    private val backend: CloudStorageBackend,
    private val allowWeakEtag: Boolean = false,
) {
    suspend fun head(name: String, author: String): ReadingProgressCheckpoint? =
        file(name, author).read()?.latest

    suspend fun history(
        name: String,
        author: String,
        legacyHead: ReadingProgressCheckpoint? = null,
    ): List<ReadingProgressCheckpoint> {
        val document = file(name, author).read() ?: ProgressDocument()
        val latest = when {
            legacyHead == null -> document.latest
            legacyHead.progress == document.latest?.progress && legacyHead.generation == null -> document.latest
            else -> legacyHead
        }
        return listOfNotNull(latest) + (listOfNotNull(document.latest) + document.previous)
            .filterNot { it.progress.positionAndTime == latest?.progress?.positionAndTime }
            .distinctBy { it.progress.positionAndTime }
            .sortedByDescending { it.syncedAt }
            .take(maxRecords - 1)
    }

    suspend fun save(
        candidate: ReadingProgressCheckpoint,
        overwrite: Boolean = false,
        matchesCatalogue: suspend (ReadingProgress) -> Boolean = { true },
    ): ProgressMerge = file(candidate.progress.name, candidate.progress.author).edit { original ->
        val current = original ?: ProgressDocument()
        val result = mergeReadingProgress(current.latest, candidate, overwrite, matchesCatalogue)
        val updated = if (result.outcome == ProgressMerge.Outcome.WRITTEN) current.append(candidate) else null
        updated to result
    }

    suspend fun rememberWebDavHead(latest: ReadingProgressCheckpoint) {
        val progress = latest.progress
        file(progress.name, progress.author).edit { original ->
            (original ?: ProgressDocument()).append(latest) to Unit
        }
    }

    suspend fun clearHistory(name: String, author: String, legacyHead: ReadingProgressCheckpoint? = null) {
        file(name, author).edit { original ->
            original?.copy(latest = legacyHead ?: original.latest, previous = emptyList()) to Unit
        }
    }

    private fun file(name: String, author: String) = ReadingProgressCloudFile(
        backend,
        "bookProgressHistory/${readingBookKey(name, author)}.json",
        decode = { encoded ->
            json.decodeFromString<ProgressDocument>(encoded).also { document ->
                if (document.version != 1 ||
                    (listOfNotNull(document.latest) + document.previous).any { checkpoint ->
                        val progress = checkpoint.progress
                        progress.name != name || progress.author != author || !progress.isValidProgress()
                    }
                ) throw IOException("Invalid cloud reading progress")
            }
        },
        encode = { json.encodeToString(it) },
        allowWeakEtag = allowWeakEtag,
    )

    @Serializable
    private data class ProgressDocument(
        val version: Int = 1,
        val latest: ReadingProgressCheckpoint? = null,
        val previous: List<ReadingProgressCheckpoint> = emptyList(),
    ) {
        fun append(checkpoint: ReadingProgressCheckpoint): ProgressDocument =
            copy(
                latest = checkpoint,
                previous = (listOfNotNull(latest) + previous)
                    .distinctBy { it.progress.positionAndTime }
                    .dropWhile { it.progress.samePositionAs(checkpoint.progress) }
                    .sortedByDescending { it.syncedAt }
                    .take(maxRecords - 1),
            )
    }

    private companion object {
        const val maxRecords = 30
        val json = Json { ignoreUnknownKeys = true }
    }
}

internal fun readingBookKey(name: String, author: String): String =
    "${name.length}:$name$author".encodeUtf8().sha256().hex()

private val ReadingProgress.positionAndTime: Triple<Int, Int, Long>
    get() = Triple(durChapterIndex, durChapterPos, durChapterTime)
