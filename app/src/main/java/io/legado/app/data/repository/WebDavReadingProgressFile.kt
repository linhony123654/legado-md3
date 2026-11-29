package io.legado.app.data.repository

import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.model.ReadingProgressCheckpoint
import io.legado.app.help.AppWebDav
import io.legado.app.lib.cloud.CloudStorageBackend
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException

/** The flat payload and escaped URL are also read by older WebDAV clients. */
internal class WebDavReadingProgressFile(
    backend: CloudStorageBackend,
    name: String,
    author: String,
    allowWeakEtag: Boolean = false,
) {
    private val file = ReadingProgressCloudFile(
        backend,
        "bookProgress/${AppWebDav.getProgressFileName(name, author)}",
        decode = { encoded ->
            val payload = json.parseToJsonElement(encoded).jsonObject
            val progress = json.decodeFromJsonElement(ReadingProgress.serializer(), payload)
            if (progress.name != name || progress.author != author || !progress.isValidProgress()) {
                throw IOException("Invalid WebDAV reading progress")
            }
            ReadingProgressCheckpoint(
                progress,
                (payload["legadoSyncedAt"] as? JsonPrimitive)?.longOrNull ?: progress.durChapterTime,
                (payload["legadoDeviceName"] as? JsonPrimitive)?.contentOrNull,
                (payload["legadoGeneration"] as? JsonPrimitive)?.contentOrNull,
            )
        },
        encode = { head ->
            buildJsonObject {
                json.encodeToJsonElement(ReadingProgress.serializer(), head.progress).jsonObject.forEach { (key, value) ->
                    put(key, value)
                }
                put("legadoSyncedAt", head.syncedAt)
                head.deviceName?.let { put("legadoDeviceName", it) }
                head.generation?.let { put("legadoGeneration", it) }
            }.toString()
        },
        allowWeakEtag = allowWeakEtag,
    )

    suspend fun head(): ReadingProgressCheckpoint? = file.read()

    suspend fun save(
        candidate: ReadingProgressCheckpoint,
        overwrite: Boolean,
        matchesCatalogue: suspend (ReadingProgress) -> Boolean,
        keepPrevious: suspend (ReadingProgressCheckpoint) -> Unit,
    ): ProgressMerge = file.edit(beforeWrite = { current ->
        if (current != null && shouldRetainPreviousCheckpoint(current, candidate, overwrite)) {
            keepPrevious(current)
        }
    }) { current ->
        val result = mergeReadingProgress(current, candidate, overwrite, matchesCatalogue)
        candidate.takeIf { result.outcome == ProgressMerge.Outcome.WRITTEN } to result
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
