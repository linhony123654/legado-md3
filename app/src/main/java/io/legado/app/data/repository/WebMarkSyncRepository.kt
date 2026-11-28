package io.legado.app.data.repository

import android.content.Context
import android.util.AtomicFile
import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookMarking
import io.legado.app.data.entities.Bookmark
import io.legado.app.domain.model.WebMarkBaseline
import io.legado.app.domain.model.WebReadingMark
import io.legado.app.domain.model.WebReadingMarkChange
import io.legado.app.domain.model.WebReadingMarkRecord
import io.legado.app.domain.model.mergeWebMark
import io.legado.app.domain.model.reconcileWebMark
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
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

internal data class WebMarkSyncStatus(val conflicts: Int = 0, val failed: Boolean = false)

/** Called under the paired bookshelf's mutex after its membership has been reconciled. */
internal class WebMarkSyncRepository(context: Context, private val db: AppDatabase) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "web-mark-sync.json"))
    private var journal: Journal? = null

    suspend fun sync(address: String, token: String, shared: Set<String>): WebMarkSyncStatus {
        var state = readJournal().takeIf { it.address == address } ?: Journal(address = address)
        val captured = db.withTransaction { capture(shared) }
        val shelfKey = webShelfBookId("mark-shelf", captured.books.keys.sorted().joinToString("\u0000"))
        val changes = (captured.marks.keys + state.baselines.keys).mapNotNull { key ->
            val local = captured.marks[key]
            val previous = state.baselines[key]
            // An existing mark can leave the shared view when its book becomes private or is removed.
            if (local == null && (key in captured.localKeys || previous?.bookId !in captured.books)) {
                return@mapNotNull null
            }
            if (local != null && previous != null && local.bookId != previous.bookId) return@mapNotNull null
            if (local?.hash == previous?.localHash) return@mapNotNull null
            val bookId = local?.bookId ?: previous?.bookId ?: return@mapNotNull null
            val revision = previous?.revision.orEmpty()
            if (local == null && revision.isEmpty()) return@mapNotNull null
            WebReadingMarkChange(key, bookId, revision, local?.mark)
        }
        for (batch in changes.chunked(20)) {
            val request = request(address, token).post(json.encodeToString(Changes(batch)).toRequestBody(jsonType)).build()
            val response = cloudHttpClient.cloudCall(request).use { it.readReply() }
            val updated = db.withTransaction { acknowledge(shared, state.baselines, captured, batch, response) }
            state = state.copy(baselines = updated)
            writeJournal(state)
        }

        val known = state.etag.takeIf { state.shelfKey == shelfKey }
        var after: String? = null
        var etag = known
        var initial = true
        do {
            val url = address.toHttpUrl().newBuilder().addPathSegments(path).apply {
                after?.let { addQueryParameter("after", it) }
            }.build()
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").apply {
                if (initial && known != null) header("If-None-Match", known)
            }.build()
            val reply = cloudHttpClient.cloudCall(request).use { response ->
                if (initial && response.code == 304) null
                else {
                    if (initial) etag = response.header("ETag")
                    response.readReply()
                }
            } ?: break
            val updated = db.withTransaction { receive(shared, state.baselines, reply.records) }
            state = state.copy(baselines = updated)
            writeJournal(state)
            val next = reply.next?.takeIf(String::isNotEmpty)
            if (next != null && (next.length > 260 || after?.let { next <= it } == true)) throw IOException("Invalid mark cursor")
            after = next
            initial = false
        } while (after != null)
        writeJournal(state.copy(etag = etag, shelfKey = shelfKey))
        val conflicts = state.baselines.values.count { it.conflict && it.bookId in captured.books }
        return WebMarkSyncStatus(conflicts)
    }

    fun disconnect() {
        file.delete()
        journal = null
    }

    private suspend fun acknowledge(
        shared: Set<String>,
        previous: Map<String, WebMarkBaseline>,
        captured: Snapshot,
        batch: List<WebReadingMarkChange>,
        response: Reply,
    ): Map<String, WebMarkBaseline> {
        val current = capture(shared)
        val results = response.records.associateBy { it.key }
        val conflicts = response.conflicts.toHashSet()
        val updated = previous.toMutableMap()
        for (sent in batch) {
            if (sent.bookId !in current.books) continue
            val remote = results[sent.key]?.takeIf { it.bookId == sent.bookId }
            val local = current.marks[sent.key]
            if (sent.key in current.localKeys && local?.bookId != sent.bookId) continue
            val sentHash = captured.marks[sent.key]?.hash
            if (sent.key in conflicts) {
                val baseline = remote?.baseline(local?.hash)
                    ?: (previous[sent.key] ?: WebMarkBaseline(sent.bookId)).copy(localHash = local?.hash)
                updated[sent.key] = baseline.copy(conflict = true)
            } else {
                if (remote == null) throw IOException("Missing confirmation for reading mark")
                val book = current.books.getValue(remote.bookId)
                val remoteHash = remote.mark?.fingerprint()
                if (local?.hash == sentHash && local?.hash != remoteHash) {
                    updated[sent.key] = remote.baseline(apply(remote, local?.mark, book))
                } else {
                    updated[sent.key] = remote.baseline(sentHash)
                }
            }
        }
        return updated
    }

    private suspend fun receive(
        shared: Set<String>,
        previous: Map<String, WebMarkBaseline>,
        entries: List<WebReadingMarkRecord>,
    ): Map<String, WebMarkBaseline> {
        val current = capture(shared)
        val updated = previous.toMutableMap()
        for (remote in entries) {
            val book = current.books[remote.bookId] ?: continue
            val local = current.marks[remote.key]
            if (remote.key in current.localKeys && local?.bookId != remote.bookId) continue
            val result = reconcileWebMark(previous[remote.key], local?.hash, remote, remote.mark?.fingerprint())
            updated[remote.key] = if (result.apply) result.baseline.copy(localHash = apply(remote, local?.mark, book))
                else result.baseline
        }
        return updated
    }

    private suspend fun capture(shared: Set<String>): Snapshot {
        val privateMask = db.bookGroupDao.all.webShelfPrivateMask()
        val books = db.bookDao.getAll().asSequence()
            .filter { !it.isNotShelf && it.canShareWithWeb(privateMask) }
            .associateBy { webShelfBookId(it.origin, it.bookUrl) }.filterKeys(shared::contains)
        val byURL = books.entries.associate { (id, book) -> book.bookUrl to id }
        val localKeys = mutableSetOf<String>()
        val marks = mutableMapOf<String, CapturedMark>()
        fun add(mark: WebReadingMark) {
            localKeys += mark.key
            val bookId = byURL[mark.bookUrl] ?: return
            marks[mark.key] = CapturedMark(bookId, mark, mark.fingerprint())
        }
        db.bookmarkDao.all.forEach { row ->
            add(WebReadingMark(time = row.time, bookName = row.bookName, bookAuthor = row.bookAuthor,
                bookUrl = row.bookUrl, chapterIndex = row.chapterIndex, chapterName = row.chapterName,
                chapterPos = row.chapterPos, bookText = row.bookText, content = row.content))
        }
        db.bookMarkingDao.all.forEach { row ->
            add(WebReadingMark(id = row.id, bookName = row.bookName, bookAuthor = row.bookAuthor,
                bookUrl = row.bookUrl, chapterIndex = row.chapterIndex, chapterName = row.chapterName,
                anchorJson = row.anchorJson, styleJson = row.styleJson.orEmpty(), note = row.note,
                enabled = row.enabled, createdAt = row.createdAt, updatedAt = row.updatedAt))
        }
        return Snapshot(books, localKeys, marks)
    }

    private suspend fun apply(record: WebReadingMarkRecord, local: WebReadingMark?, book: Book): String? {
        val received = record.mark
        if (received == null) {
            if (local == null) return null
            if (local.time != 0L) db.bookmarkDao.delete(Bookmark(time = local.time))
            else db.bookMarkingDao.delete(local.id)
            return null
        }
        val mark = mergeWebMark(received, local)
        if (mark.bookUrl != book.bookUrl) throw IOException("Reading mark source changed")
        if (mark.time != 0L) {
            db.bookmarkDao.insert(Bookmark(time = mark.time, bookName = book.name, bookAuthor = book.author,
                bookUrl = book.bookUrl, chapterIndex = mark.chapterIndex ?: 0, chapterPos = mark.chapterPos,
                chapterName = mark.chapterName, bookText = mark.bookText, content = mark.content))
        } else {
            db.bookMarkingDao.upsert(BookMarking(id = mark.id, bookUrl = book.bookUrl,
                bookName = book.name, bookAuthor = book.author, chapterIndex = mark.chapterIndex,
                anchorJson = mark.anchorJson, styleJson = mark.styleJson.ifEmpty { null }, note = mark.note,
                chapterName = mark.chapterName, enabled = mark.enabled != false,
                createdAt = mark.createdAt, updatedAt = mark.updatedAt))
        }
        return mark.fingerprint()
    }

    private fun request(address: String, token: String) =
        Request.Builder().url(address.toHttpUrl().newBuilder().addPathSegments(path).build())
            .header("Authorization", "Bearer $token")

    private suspend fun Response.readReply(): Reply {
        if (!isSuccessful) throw IOException("Reading mark sync unavailable")
        val output = ByteArrayOutputStream()
        body.byteStream().copyBoundedTo(output, 32L shl 20)
        return json.decodeFromString<Reply>(output.toString(Charsets.UTF_8.name())).also { reply ->
            val valid = reply.records.all { row ->
                digest.matches(row.bookId) && digest.matches(row.revision) && row.version > 0 &&
                    (row.mark == null || row.mark.key == row.key)
            }
            if (!valid || reply.records.map { it.key }.distinct().size != reply.records.size) {
                throw IOException("Invalid reading mark response")
            }
        }
    }

    private fun WebReadingMark.fingerprint(): String = webShelfBookId(
        "reading-mark-v1", json.encodeToString(copy(bookName = "", bookAuthor = "", updatedAt = 0,
            enabled = if (time == 0L) enabled != false else null)),
    )

    private fun WebReadingMarkRecord.baseline(hash: String?) = WebMarkBaseline(bookId, revision, version, hash)

    private fun readJournal(): Journal = journal ?: try {
        json.decodeFromString<Journal>(file.readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        Journal()
    }.also { journal = it }

    private fun writeJournal(value: Journal) {
        if (value == journal) return
        val output = file.startWrite()
        try {
            output.write(json.encodeToString(value).encodeToByteArray())
            file.finishWrite(output)
            journal = value
        } catch (exception: Exception) {
            file.failWrite(output)
            throw exception
        }
    }

    private data class CapturedMark(val bookId: String, val mark: WebReadingMark, val hash: String)
    private data class Snapshot(val books: Map<String, Book>, val localKeys: Set<String>, val marks: Map<String, CapturedMark>)

    @Serializable
    private data class Journal(
        val address: String = "",
        val shelfKey: String = "",
        val etag: String? = null,
        val baselines: Map<String, WebMarkBaseline> = emptyMap(),
    )

    @Serializable
    private data class Changes(val changes: List<WebReadingMarkChange>)

    @Serializable
    private data class Reply(
        val records: List<WebReadingMarkRecord>,
        val conflicts: List<String> = emptyList(),
        val next: String? = null,
    )

    private companion object {
        const val path = "api/v1/reading-marks/android/sync"
        val digest = Regex("[a-f0-9]{64}")
        val json = Json { ignoreUnknownKeys = true }
        val jsonType = "application/json".toMediaType()
    }
}
