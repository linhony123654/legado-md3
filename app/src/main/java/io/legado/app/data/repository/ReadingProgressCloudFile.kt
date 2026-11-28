package io.legado.app.data.repository

import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.model.ReadingProgressCheckpoint
import io.legado.app.domain.model.comparePosition
import io.legado.app.lib.cloud.CloudHttpException
import io.legado.app.lib.cloud.CloudRead
import io.legado.app.lib.cloud.CloudStorageBackend
import io.legado.app.lib.cloud.CloudWriteCondition
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal class ProgressVersionException : IOException("Cloud storage did not validate the progress version")

/** Applies the merge to the exact version read, including after a competing write. */
internal class ReadingProgressCloudFile<T>(
    private val backend: CloudStorageBackend,
    private val path: String,
    private val decode: (String) -> T,
    private val encode: (T) -> String,
    private val allowWeakEtag: Boolean = false,
) {
    suspend fun read(): T? = readVersion()?.contents

    suspend fun <R> edit(
        beforeWrite: suspend (T?) -> Unit = {},
        change: suspend (T?) -> Pair<T?, R>,
    ): R {
        var unconditionalFallback = false
        repeat(5) {
            val stored = readVersion()
            val condition = when {
                unconditionalFallback && allowWeakEtag -> null
                stored == null -> CloudWriteCondition.Absent
                else -> strongVersionOrNull(stored)?.let { CloudWriteCondition.Matches(it) }
                    ?: if (allowWeakEtag) null else throw ProgressVersionException()
            }
            val (replacement, result) = change(stored?.contents)
            if (replacement == null || replacement == stored?.contents) return result
            val data = encode(replacement).encodeToByteArray()
            if (data.size > maxBytes) throw IOException("Cloud reading progress is too large")
            beforeWrite(stored?.contents)
            try {
                backend.put(path, data.toRequestBody(contentType), condition)
                if (stored == null && !allowWeakEtag) strongVersion(readVersion())
                return result
            } catch (error: CloudHttpException) {
                when (error.status) {
                    409, 412 -> Unit
                    405, 428, 501 -> {
                        if (allowWeakEtag && condition != null) {
                            unconditionalFallback = true
                        } else {
                            throw ProgressVersionException()
                        }
                    }
                    else -> throw error
                }
            }
        }
        throw IOException("Cloud reading progress changed repeatedly. Try again.")
    }

    private suspend fun readVersion(): CloudRead<T>? =
        backend.read(path) { decode(it.readUtf8(maxBytes)) }

    private fun strongVersionOrNull(stored: CloudRead<T>?): String? =
        stored?.etag?.takeIf { it.length > 2 && it.startsWith('"') && it.endsWith('"') }

    private fun strongVersion(stored: CloudRead<T>?): String =
        strongVersionOrNull(stored) ?: throw ProgressVersionException()

    companion object {
        private const val maxBytes = 256L * 1024
        private val contentType = "application/json".toMediaType()
    }
}

internal data class ProgressMerge(
    val head: ReadingProgressCheckpoint?,
    val outcome: Outcome,
) {
    enum class Outcome { WRITTEN, KEPT, GENERATION_CHANGED, DIFFERENT_CATALOGUE }
}

internal suspend fun mergeReadingProgress(
    current: ReadingProgressCheckpoint?,
    candidate: ReadingProgressCheckpoint,
    overwrite: Boolean,
    matchesCatalogue: suspend (ReadingProgress) -> Boolean,
): ProgressMerge {
    require(candidate.progress.isValidProgress()) { "Invalid reading position" }
    if (overwrite) {
        if (current?.generation == candidate.generation) return ProgressMerge(current, ProgressMerge.Outcome.KEPT)
        return ProgressMerge(candidate, ProgressMerge.Outcome.WRITTEN)
    }
    if (current?.generation != candidate.generation) {
        return ProgressMerge(current, ProgressMerge.Outcome.GENERATION_CHANGED)
    }
    if (current != null && !matchesCatalogue(current.progress)) {
        return ProgressMerge(current, ProgressMerge.Outcome.DIFFERENT_CATALOGUE)
    }
    if (current != null && candidate.progress.comparePosition(current.progress) <= 0) {
        return ProgressMerge(current, ProgressMerge.Outcome.KEPT)
    }
    return ProgressMerge(candidate, ProgressMerge.Outcome.WRITTEN)
}

internal fun ReadingProgress.isValidProgress(): Boolean = durChapterIndex >= 0 &&
    durChapterPos in 0 until Int.MAX_VALUE
