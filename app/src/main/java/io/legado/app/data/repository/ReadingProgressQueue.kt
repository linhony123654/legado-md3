package io.legado.app.data.repository

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import io.legado.app.domain.model.ReadingProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Device-local queue and the last explicit cloud overwrite this device accepted for each book. */
internal class ReadingProgressQueue(
    file: File,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) {
    private val store = DataStoreFactory.create(
        serializer = QueueSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler { emptyMap() },
        scope = scope,
        produceFile = { file },
    )
    val entries get() = store.data

    suspend fun get(key: String): LocalReadingProgress = store.data.first()[key] ?: LocalReadingProgress()

    suspend fun update(key: String, change: (LocalReadingProgress) -> LocalReadingProgress) {
        store.updateData { entries ->
            val current = entries[key] ?: LocalReadingProgress()
            val next = change(current)
            if (next == current) entries else entries + (key to next)
        }
    }

    private object QueueSerializer : Serializer<Map<String, LocalReadingProgress>> {
        private val json = Json { ignoreUnknownKeys = true }
        override val defaultValue: Map<String, LocalReadingProgress> = emptyMap()

        override suspend fun readFrom(input: InputStream): Map<String, LocalReadingProgress> = try {
            json.decodeFromString(input.readBytes().decodeToString())
        } catch (error: SerializationException) {
            throw CorruptionException("Invalid local reading progress queue", error)
        }

        override suspend fun writeTo(t: Map<String, LocalReadingProgress>, output: OutputStream) {
            output.write(json.encodeToString(t).encodeToByteArray())
        }
    }
}

@Serializable
internal data class LocalReadingProgress(
    val generation: String? = null,
    val pending: PendingReadingProgress? = null,
    val duringOverwrite: PendingReadingProgress? = null,
    val settled: ReadingProgress? = null,
    val recoverable: ReadingProgress? = null,
    val initialized: Boolean = false,
)

@Serializable
internal data class PendingReadingProgress(
    val bookUrl: String,
    val progress: ReadingProgress,
    val generation: String?,
)
