package io.legado.app.data.repository

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.readRecord.ReadRecordIdentity
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.domain.model.WebReadingHistoryCursor
import io.legado.app.domain.model.WebReadingHistoryPage
import io.legado.app.domain.model.WebReadingHistorySession
import io.legado.app.domain.model.WebReadingPeriod
import io.legado.app.domain.model.WebReadingReport
import io.legado.app.domain.model.webSha256
import io.legado.app.domain.model.webShelfBookId
import io.legado.app.help.book.isNotShelf
import io.legado.app.lib.cloud.cloudCall
import io.legado.app.lib.cloud.cloudHttpClient
import io.legado.app.lib.cloud.copyBoundedTo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.ZoneId

internal enum class WebReadingHistoryStatus { Uploading, Current, Failed }
internal enum class WebReadingViewProblem {
    Unpaired, Unauthorized, PermissionRequired, Unsupported, Unavailable;

    companion object {
        fun fromHttpStatus(code: Int) = when (code) {
            401 -> Unauthorized
            403 -> PermissionRequired
            404 -> Unsupported
            else -> Unavailable
        }
    }
}
internal class WebReadingViewFailure(val problem: WebReadingViewProblem) : IOException()

/** Uploads complete local sessions and reads reports scoped to the paired bookshelf. */
internal class WebReadingHistoryRepository(context: Context, private val db: AppDatabase) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "web-reading-history.json"))
    private var journal: Journal? = null
    private var lastChecked = 0L

    suspend fun sync(address: String, token: String, shared: Set<String>, rescan: Boolean): WebReadingHistoryStatus {
        val previous = readJournal()
        var cursor = previous.cursor.takeIf { previous.address == address } ?: WebReadingHistoryCursor()
        if (!rescan && previous.address == address && cursor.complete &&
            lastChecked != 0L && SystemClock.elapsedRealtime() - lastChecked < 30_000L) {
            return WebReadingHistoryStatus.Current
        }
        val localZone = ZoneId.systemDefault().id
        val zone = localZone.takeIf { it in ZoneId.getAvailableZoneIds() } ?: "UTC"
        val devices = mutableMapOf<String, String>()
        for (attempt in 0..1) {
            val captured = db.withTransaction { capture(shared, cursor, rescan && attempt == 0) }
            cursor = captured.cursor
            var rewind = false
            var ignored = false
            for (page in captured.rows.chunked(96).ifEmpty { listOf(emptyList()) }) {
                val sessions = page.mapNotNull { row ->
                    val scope = captured.books[row.bookUrl] ?: return@mapNotNull null
                    if (scope.identity != ReadRecordIdentity.key(row.bookName, row.bookAuthor) ||
                        row.startTime < 946684800000L || row.endTime <= row.startTime ||
                        row.endTime - row.startTime > 604_800_000L || row.words !in 0L until 10_000_000L) {
                        return@mapNotNull null
                    }
                    WebReadingHistorySession(scope.id, devices.getOrPut(row.deviceId) { webSha256(row.deviceId) },
                        row.startTime, row.endTime, row.words.toInt())
                }
                val receipt = exchange(address, token, Upload(cursor.checkpoint, zone, sessions))
                if (receipt.reset) {
                    cursor = cursor.rewind()
                    writeJournal(Journal(address, cursor))
                    rewind = true
                    break
                }
                if (receipt.stored + receipt.existing + receipt.ignored != sessions.size ||
                    receipt.acknowledged.size != receipt.stored + receipt.existing) {
                    throw IOException("Incomplete reading history receipt")
                }
                ignored = ignored || receipt.ignored != 0
                cursor = cursor.copy(after = page.lastOrNull()?.id ?: cursor.after, checkpoint = receipt.checkpoint)
                writeJournal(Journal(address, cursor))
            }
            if (!rewind) {
                val complete = captured.rows.size < pageSize
                writeJournal(Journal(address, cursor.copy(complete = complete)))
                lastChecked = if (ignored) 0 else SystemClock.elapsedRealtime()
                return when {
                    ignored -> WebReadingHistoryStatus.Failed
                    complete -> WebReadingHistoryStatus.Current
                    else -> WebReadingHistoryStatus.Uploading
                }
            }
        }
        throw IOException("Reading history checkpoint changed during upload")
    }

    fun disconnect() {
        file.delete()
        journal = null
        lastChecked = 0
    }

    suspend fun report(address: String, token: String, period: WebReadingPeriod): WebReadingReport =
        read(address, token, period, "report")

    suspend fun history(
        address: String, token: String, period: WebReadingPeriod, after: String? = null,
    ): WebReadingHistoryPage = read(address, token, period, "history", after)

    private suspend inline fun <reified T> read(
        address: String, token: String, period: WebReadingPeriod, path: String, after: String? = null,
    ): T {
        val url = address.toHttpUrl().newBuilder()
            .addPathSegments("api/v1/reading-stats/android/$path")
            .addQueryParameter("period", period.kind)
            .addQueryParameter("date", period.date.toString())
            .addQueryParameter("tz", period.zone.id)
            .apply { if (after != null) addQueryParameter("after", after) }
            .build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        return cloudHttpClient.cloudCall(request).use { response ->
            if (!response.isSuccessful) {
                throw WebReadingViewFailure(WebReadingViewProblem.fromHttpStatus(response.code))
            }
            val output = ByteArrayOutputStream()
            response.body.byteStream().copyBoundedTo(output, 512L shl 10)
            json.decodeFromString<ReadReply<T>>(output.toString(Charsets.UTF_8.name())).data
        }
    }

    private suspend fun capture(shared: Set<String>, cursor: WebReadingHistoryCursor, rescan: Boolean): Captured {
        val privateMask = db.bookGroupDao.all.webShelfPrivateMask()
        val books = db.bookDao.getAll().mapNotNull { book ->
            if (book.isNotShelf || !book.canShareWithWeb(privateMask)) return@mapNotNull null
            val id = webShelfBookId(book.origin, book.bookUrl)
            if (id !in shared) return@mapNotNull null
            book.bookUrl to BookScope(id, ReadRecordIdentity.key(book.name, book.author))
        }.toMap()
        val shelf = webSha256(books.values.map { it.id + "\u0000" + it.identity }.sorted().joinToString("\u0001"))
        val next = cursor.forScope(shelf, db.readRecordDao.webHistoryLatestId(), rescan)
        return Captured(next, books, db.readRecordDao.webHistoryAfter(next.after, pageSize))
    }

    private suspend fun exchange(address: String, token: String, data: Upload): Receipt {
        val url = address.toHttpUrl().newBuilder().addPathSegments("api/v1/reading-stats/android/sync").build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
            .post(json.encodeToString(data).toRequestBody(jsonType)).build()
        return cloudHttpClient.cloudCall(request).use { response ->
            if (!response.isSuccessful) throw IOException("Reading history upload unavailable")
            val output = ByteArrayOutputStream()
            response.body.byteStream().copyBoundedTo(output, 32L shl 10)
            json.decodeFromString<Reply>(output.toString(Charsets.UTF_8.name())).data
        }
    }

    private fun readJournal(): Journal = journal ?: try {
        json.decodeFromString<Journal>(file.readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        Journal()
    }.also { journal = it }

    private fun writeJournal(value: Journal) {
        if (value == journal) return
        val stream = file.startWrite()
        try {
            stream.write(json.encodeToString(value).encodeToByteArray())
            file.finishWrite(stream)
            journal = value
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    private data class BookScope(val id: String, val identity: String)
    private data class Captured(
        val cursor: WebReadingHistoryCursor,
        val books: Map<String, BookScope>,
        val rows: List<ReadRecordSession>,
    )

    @Serializable
    private data class Journal(val address: String = "", val cursor: WebReadingHistoryCursor = WebReadingHistoryCursor())

    @Serializable
    private data class Upload(val checkpoint: String, val timezone: String, val sessions: List<WebReadingHistorySession>)

    @Serializable
    private data class Receipt(
        val checkpoint: String = "",
        val reset: Boolean = false,
        val stored: Int,
        val existing: Int,
        val ignored: Int,
        val acknowledged: List<Int>,
    )

    @Serializable
    private data class Reply(val data: Receipt)

    @Serializable
    private data class ReadReply<T>(val data: T)

    private companion object {
        const val pageSize = 384
        val json = Json { ignoreUnknownKeys = true }
        val jsonType = "application/json".toMediaType()
    }
}
