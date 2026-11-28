package io.legado.app.data.repository

import android.content.Context
import android.util.AtomicFile
import androidx.room.withTransaction
import io.legado.app.constant.BookType
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.domain.model.WebReadingPeriod
import io.legado.app.domain.model.WebShelfBook
import io.legado.app.domain.model.WebShelfBookOrder
import io.legado.app.domain.model.WebShelfGroup
import io.legado.app.domain.model.WebShelfOrderState
import io.legado.app.domain.model.WebShelfRecord
import io.legado.app.domain.model.WebShelfSnapshot
import io.legado.app.domain.model.applyWebShelfOrder
import io.legado.app.domain.model.deferWebShelfRecord
import io.legado.app.domain.model.relativeWebShelfOrderChanged
import io.legado.app.domain.model.webShelfBookId
import io.legado.app.domain.model.webShelfChanges
import io.legado.app.domain.model.webShelfOrderEdit
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isNotShelf
import io.legado.app.lib.cloud.cloudCall
import io.legado.app.lib.cloud.cloudHttpClient
import io.legado.app.lib.cloud.copyBoundedTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

internal enum class WebShelfProblem { InvalidConnection, Unauthorized, Unreachable, ServerReset, Conflict }

internal data class WebShelfStatus(
    val address: String? = null,
    val completedAt: Long = 0,
    val syncing: Boolean = false,
    val problem: WebShelfProblem? = null,
    val marks: WebMarkSyncStatus? = null,
    val history: WebReadingHistoryStatus? = null,
    val supportsSharedReading: Boolean = false,
) {
    val sharedReadingAddress: String? get() = address.takeIf { supportsSharedReading }
}

@Serializable
private data class WebShelfConnection(val address: String, val token: String)

@Serializable
private data class ShelfJournal(
    val connection: WebShelfConnection? = null,
    val local: Map<String, WebShelfRecord> = emptyMap(),
    val revisions: Map<String, Long> = emptyMap(),
    val groups: Map<String, Long> = emptyMap(),
    val bookOrder: WebShelfOrderState? = null,
    val etag: String? = null,
)

internal class WebShelfRepository(
    context: Context,
    private val db: AppDatabase,
    private val httpClient: OkHttpClient = cloudHttpClient,
) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "web-shelf-sync.json"))
    private val markSync = WebMarkSyncRepository(context, db)
    private val readingHistory = WebReadingHistoryRepository(context, db)
    private val mutex = Mutex()
    private val scope = CoroutineScope(IO + SupervisorJob())
    private var journal: ShelfJournal? = null
    private val _status = MutableStateFlow(WebShelfStatus())
    val status = _status.asStateFlow()

    fun start() = scope.launch {
        mutex.withLock { reportStatus { _status.value = WebShelfStatus(address = readJournal().connection?.address) } }
        combine(LifecycleHelp.appVisible, status.map { it.address }.distinctUntilChanged()) { visible, address ->
            visible && address != null
        }.distinctUntilChanged().collectLatest { active ->
            if (active) {
                var consecutiveFailures = 0
                while (true) {
                    sync(rescanHistory = false)
                    val problem = _status.value.problem
                    if (problem == null || problem == WebShelfProblem.Conflict) {
                        consecutiveFailures = 0
                    } else {
                        consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(3)
                    }
                    val intervalMs = when (consecutiveFailures) {
                        0 -> 30_000L
                        1 -> 45_000L
                        2 -> 90_000L
                        else -> 120_000L
                    }
                    delay(intervalMs)
                }
            }
        }
    }

    suspend fun connect(address: String, token: String) = withContext(IO) {
        mutex.withLock {
            val normalized = normalizeServiceBaseUrl(address)
            val secret = token.trim()
            if (normalized == null || !tokenPattern.matches(secret)) {
                _status.value = _status.value.copy(problem = WebShelfProblem.InvalidConnection)
                return@withLock
            }
            val candidate = WebShelfConnection(normalized, secret)
            reportStatus {
                val advertised = exchange(candidate)
                val previous = readJournal()
                writeJournal(if (previous.connection?.address == candidate.address) previous.copy(connection = candidate, etag = null)
                    else ShelfJournal(connection = candidate))
                _status.value = WebShelfStatus(
                    address = candidate.address, syncing = true, supportsSharedReading = advertised.historySync,
                )
                syncLocked(rescanHistory = true)
            }
        }
    }

    suspend fun disconnect() = withContext(IO) {
        mutex.withLock {
            reportStatus {
                writeJournal(ShelfJournal())
                markSync.disconnect()
                readingHistory.disconnect()
                _status.value = WebShelfStatus()
            }
        }
    }

    suspend fun sync(rescanHistory: Boolean = true) = withContext(IO) {
        mutex.withLock { reportStatus { syncLocked(rescanHistory) } }
    }

    suspend fun sharedReadingOverview(period: WebReadingPeriod) = withReadingConnection { connection ->
        val report = readingHistory.report(connection.address, connection.token, period)
        report to readingHistory.history(connection.address, connection.token, period)
    }

    suspend fun sharedReadingHistory(period: WebReadingPeriod, after: String? = null) = withReadingConnection { connection ->
        readingHistory.history(connection.address, connection.token, period, after)
    }

    private suspend fun <T> withReadingConnection(read: suspend (WebShelfConnection) -> T): T = withContext(IO) {
        val connection = mutex.withLock {
            val paired = readJournal().connection ?: throw WebReadingViewFailure(WebReadingViewProblem.Unpaired)
            if (paired.address != status.value.sharedReadingAddress) {
                throw WebReadingViewFailure(WebReadingViewProblem.Unsupported)
            }
            paired
        }
        read(connection)
    }

    private suspend fun syncLocked(rescanHistory: Boolean) {
        val old = readJournal()
        val connection = old.connection ?: return
        _status.value = _status.value.copy(syncing = true)
        val aliases = old.groups.toMutableMap()
        val capturedOrder = mutableListOf<String>()
        val sent = db.withTransaction {
            snapshot(aliases, db.bookGroupDao.all, db.bookDao.getAll(), capturedOrder)
        }
        if (aliases != old.groups) writeJournal(old.copy(groups = aliases.toMap()))
        val changes = webShelfChanges(old.local, sent, old.revisions)
        val conflicts = mutableSetOf<String>()
        var remote = WebShelfSnapshot()
        var remoteEtag = old.etag
        val localOrderChanged = old.bookOrder != null && relativeWebShelfOrderChanged(capturedOrder, old.bookOrder.local)
        if (changes.isEmpty() && !localOrderChanged && old.etag != null && !rescanHistory) {
            val check = exchangeIfModified(connection, old.etag)
            if (check == null) {
                val shared = old.local.entries.filter { !it.value.deleted && it.value.book != null }.mapTo(mutableSetOf()) { it.key }
                val marks = if (_status.value.marks != null) {
                    try {
                        markSync.sync(connection.address, connection.token, shared)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        WebMarkSyncStatus(failed = true)
                    }
                } else null
                val history = if (_status.value.supportsSharedReading) {
                    try {
                        readingHistory.sync(connection.address, connection.token, shared, rescan = false)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        WebReadingHistoryStatus.Failed
                    }
                } else null
                _status.value = _status.value.copy(
                    completedAt = System.currentTimeMillis(),
                    syncing = false,
                    marks = marks,
                    history = history,
                )
                return
            }
            remote = check.first
            remoteEtag = check.second
        } else {
            for (page in changes.chunked(150).ifEmpty { listOf(emptyList()) }) {
                val (snapshot, etag) = exchangeWithEtag(connection, page)
                remote = snapshot
                remoteEtag = etag
                conflicts += remote.conflicts
            }
        }
        _status.value = _status.value.copy(supportsSharedReading = remote.historySync)
        if (remote.revision < (old.revisions.values.maxOrNull() ?: 0)) {
            throw SyncFailure(WebShelfProblem.ServerReset)
        }
        val confirmedOrder = mutableListOf<String>()
        val confirmed = db.withTransaction {
            val initialGroups = db.bookGroupDao.all.associateBy { it.groupId }
            val nativeGroups = initialGroups.toMutableMap()
            var books = db.bookDao.getAll().associateByTo(mutableMapOf()) { it.bookUrl }
            val current = snapshot(aliases, nativeGroups.values, books.values, confirmedOrder)
            val initialAliases = aliases.toMap()
            val deferred = remote.records.filter { row ->
                deferWebShelfRecord(sent[row.id], current[row.id], row, old.revisions[row.id])
            }.mapTo(mutableSetOf()) { it.id }
            conflicts += remote.records.filter { current[it.id] != sent[it.id] && it.id !in deferred }.map { it.id }
            val applicable = remote.records.filterNot { it.id in deferred }
            val reserved = aliases.values.toMutableSet()
            for (record in applicable) {
                if (record.group == null || record.id in aliases) continue
                val unused = (0..63).map { 1L.shl(it) }.firstOrNull {
                    it !in nativeGroups && it !in reserved
                } ?: run { conflicts += record.id; continue }
                aliases[record.id] = unused
                reserved += unused
            }
            // Persist new aliases before applying them so an interrupted apply cannot duplicate a group.
            writeJournal(old.copy(groups = aliases.toMap()))
            applyGroups(applicable, aliases, nativeGroups)
            val privateMask = nativeGroups.values.webShelfPrivateMask()
            // Removing a group also updates membership in Room, including books outside the shared shelf.
            if (initialGroups.keys.any { it !in nativeGroups }) {
                books = db.bookDao.getAll().associateByTo(mutableMapOf()) { it.bookUrl }
            }
            val booksChanged = applyBooks(applicable, sent, old, aliases, nativeGroups, privateMask, books)
            val reconciled = if (booksChanged || nativeGroups != initialGroups || aliases != initialAliases) {
                confirmedOrder.clear()
                snapshot(aliases, nativeGroups.values, books.values, confirmedOrder)
            } else current

            // If a concurrent Web edit rejected a privacy withdrawal, retry the tombstone
            // against the new server version. The private representation never enters the request.
            for (record in remote.records) {
                if (record.deleted || record.id in reconciled) continue
                val previouslyShared = sent[record.id] ?: old.local[record.id] ?: continue
                val localGroup = aliases[record.id]?.let(nativeGroups::get)
                val localBook = previouslyShared.book?.let { books[it.bookUrl] }
                if (localGroup?.isPrivate == true || localBook?.let { it.isPrivate || (it.group and privateMask) != 0L } == true) {
                    reconciled[record.id] = previouslyShared
                }
            }
            for (id in deferred) {
                val value = sent[id]
                if (value == null) reconciled.remove(id) else reconciled[id] = value
            }
            reconciled.toMap()
        }
        val synced = old.copy(
            local = confirmed,
            revisions = remote.records.associate { it.id to it.revision },
            groups = aliases.toMap(),
            etag = remoteEtag,
        )
        writeJournal(synced)
        var orderConflict = false
        var orderEdited = false
        remote.bookOrder?.let { remoteOrder ->
            val eligible = confirmedOrder.toHashSet()
            val captured = capturedOrder.filter(eligible::contains)
            val edit = if (relativeWebShelfOrderChanged(captured, confirmedOrder)) null
                else webShelfOrderEdit(old.bookOrder, captured, remoteOrder)
            val proposed = edit?.books.orEmpty()
            if (proposed.size > bookOrderLimit) {
                orderConflict = true
            } else {
                val (latest, rejected) = if (proposed.isEmpty()) remoteOrder to false
                    else exchangeBookOrder(connection, remoteOrder.revision, proposed)
                orderConflict = edit?.conflict == true || rejected
                orderEdited = proposed.isNotEmpty() && !rejected
                if (latest != old.bookOrder?.remote || confirmedOrder != old.bookOrder.local) {
                    writeJournal(synced.copy(bookOrder = applyBookOrder(captured, latest)))
                }
            }
        }
        val shared = if (remote.markSync || remote.historySync) {
            remote.records.filter { !it.deleted && it.book != null }.mapTo(mutableSetOf()) { it.id }
        } else emptySet()
        val marks = if (remote.markSync) {
            try {
                markSync.sync(connection.address, connection.token, shared)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                WebMarkSyncStatus(failed = true)
            }
        } else null
        val history = if (remote.historySync) {
            try {
                readingHistory.sync(connection.address, connection.token, shared, rescanHistory)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                WebReadingHistoryStatus.Failed
            }
        } else null
        _status.value = WebShelfStatus(
            address = connection.address,
            completedAt = System.currentTimeMillis(),
            problem = WebShelfProblem.Conflict.takeIf { conflicts.isNotEmpty() || orderConflict ||
                _status.value.problem == WebShelfProblem.Conflict && changes.isEmpty() && !orderEdited },
            marks = marks,
            history = history,
            supportsSharedReading = remote.historySync,
        )
    }

    private fun snapshot(
        aliases: MutableMap<String, Long>,
        groups: Collection<BookGroup>,
        books: Collection<Book>,
        order: MutableList<String>,
    ): MutableMap<String, WebShelfRecord> {
        val privateMask = groups.webShelfPrivateMask()
        val records = linkedMapOf<String, WebShelfRecord>()
        val groupIDs = aliases.entries.associate { (id, local) -> local to id }.toMutableMap()
        for (group in groups) {
            if (!group.groupId.isGroupFlag() || group.isPrivate || group.groupName.isBlank()) continue
            val id = groupIDs.getOrPut(group.groupId) {
                "g-${UUID.randomUUID()}".also { aliases[it] = group.groupId }
            }
            records[id] = WebShelfRecord(id = id, group = WebShelfGroup(group.groupName, group.order))
        }
        val sharedGroups = aliases.filterKeys { it in records }
        for (book in books.sortedWith(nativeShelfOrder)) {
            if (!book.canShareWithWeb(privateMask) || book.isNotShelf) continue
            val row = WebShelfBook(
                bookUrl = book.bookUrl, origin = book.origin, name = book.name, author = book.author,
                tocUrl = book.tocUrl.takeIf { it.isWebAddress() }.orEmpty(),
                coverUrl = book.coverUrl?.takeIf { it.isWebAddress() }.orEmpty(),
                intro = book.intro.orEmpty().take(4096), kind = book.kind.orEmpty(),
                originName = book.originName,
                groups = sharedGroups.filterValues { (it and book.group) != 0L }.keys.sorted(),
            )
            val id = row.id
            records[id] = WebShelfRecord(id, book = row)
            order.add(id)
        }
        return records
    }

    private suspend fun applyBookOrder(
        captured: List<String>,
        remote: WebShelfBookOrder,
    ): WebShelfOrderState = db.withTransaction {
        val privateMask = db.bookGroupDao.all.webShelfPrivateMask()
        val shelf = db.bookDao.getAll().filterNot { it.isNotShelf }.sortedWith(nativeShelfOrder).map { book ->
            val sharedId = if (book.canShareWithWeb(privateMask)) webShelfBookId(book.origin, book.bookUrl) else null
            sharedId to book
        }
        val current = shelf.mapNotNull { it.first }
        // Keep newer native moves available for the next sync.
        if (relativeWebShelfOrderChanged(captured, current)) {
            return@withTransaction WebShelfOrderState(remote, captured)
        }
        if (!remote.arranged) return@withTransaction WebShelfOrderState(remote, current)
        val ordered = applyWebShelfOrder(shelf, remote.books)
        if (shelf != ordered) {
            val changed = ordered.mapIndexedNotNull { index, (_, book) ->
                val rank = index + 1
                book.copy(order = rank).takeIf { book.order != rank }
            }
            db.bookDao.update(*changed.toTypedArray())
        }
        WebShelfOrderState(remote, ordered.mapNotNull { it.first })
    }

    private fun applyGroups(
        records: List<WebShelfRecord>,
        aliases: MutableMap<String, Long>,
        nativeGroups: MutableMap<Long, BookGroup>,
    ) {
        for (record in records) {
            val id = aliases[record.id] ?: continue
            val current = nativeGroups[id]
            if (current?.isPrivate == true) continue
            if (record.deleted) {
                if (current != null) {
                    db.bookDao.removeGroup(id)
                    db.bookGroupDao.delete(current)
                    nativeGroups.remove(id)
                }
                aliases.remove(record.id)
            } else if (record.group != null) {
                val group = (current ?: BookGroup(groupId = id)).copy(
                    groupName = record.group.name, order = record.group.order,
                )
                if (group != current) db.bookGroupDao.insert(group)
                nativeGroups[id] = group
            }
        }
    }

    private fun applyBooks(
        records: List<WebShelfRecord>,
        sent: Map<String, WebShelfRecord>,
        old: ShelfJournal,
        aliases: Map<String, Long>,
        nativeGroups: Map<Long, BookGroup>,
        privateMask: Long,
        books: MutableMap<String, Book>,
    ): Boolean {
        var changed = false
        val managedMask = aliases.values.filter { nativeGroups[it]?.isPrivate == false }.fold(0L, Long::or)
        for (record in records) {
            val entry = record.book ?: (sent[record.id] ?: old.local[record.id])?.book ?: continue
            if (entry.id != record.id || !entry.bookUrl.isWebAddress()) continue
            val existing = books[entry.bookUrl]
            if (existing != null && (!existing.canShareWithWeb(privateMask) || existing.origin != entry.origin)) continue
            val merged = if (record.deleted) {
                if (existing == null || existing.isNotShelf) continue
                existing.copy(type = existing.type or BookType.notShelf)
            } else {
                val group = entry.groups.mapNotNull { aliases[it] }.filter { nativeGroups[it]?.isPrivate == false }
                    .fold(0L, Long::or)
                mergeWebShelfBook(existing, entry, managedMask, group)
            }
            if (existing == merged) continue
            if (existing == null) db.bookDao.insert(merged) else db.bookDao.update(merged)
            books[entry.bookUrl] = merged
            changed = true
        }
        return changed
    }

    private suspend fun exchange(connection: WebShelfConnection, records: List<WebShelfRecord>? = null): WebShelfSnapshot =
        exchangeWithEtag(connection, records).first

    private suspend fun exchangeWithEtag(
        connection: WebShelfConnection,
        records: List<WebShelfRecord>? = null,
    ): Pair<WebShelfSnapshot, String?> {
        val path = if (records == null) "api/v1/shelf" else "api/v1/shelf/sync"
        val request = shelfRequest(connection, path)
            .header("X-Legado-Shelf-Order", "1")
            .header("X-Legado-Mark-Sync", "1")
            .header("X-Legado-Reading-History", "1")
            .apply {
                if (records != null) post(json.encodeToString(Changes(records)).toRequestBody(jsonType))
            }.build()
        return httpClient.cloudCall(request).use { response ->
            response.shelfBody<WebShelfSnapshot>() to response.header("ETag")
        }
    }

    private suspend fun exchangeIfModified(
        connection: WebShelfConnection,
        etag: String,
    ): Pair<WebShelfSnapshot, String?>? {
        val request = shelfRequest(connection, "api/v1/shelf")
            .header("X-Legado-Shelf-Order", "1")
            .header("X-Legado-Mark-Sync", "1")
            .header("X-Legado-Reading-History", "1")
            .header("If-None-Match", etag)
            .build()
        return httpClient.cloudCall(request).use { response ->
            if (response.code == 304) null
            else response.shelfBody<WebShelfSnapshot>() to response.header("ETag")
        }
    }

    private suspend fun exchangeBookOrder(
        connection: WebShelfConnection,
        revision: String,
        books: List<String>,
    ): Pair<WebShelfBookOrder, Boolean> {
        val request = shelfRequest(connection, "api/v1/shelf/order").header("If-Match", "\"$revision\"")
            .put(json.encodeToString(BookOrderUpdate(books)).toRequestBody(jsonType)).build()
        return httpClient.cloudCall(request).use { response ->
            response.shelfBody<WebShelfBookOrder>(allowConflict = true) to (response.code == 409)
        }
    }

    private fun shelfRequest(connection: WebShelfConnection, path: String): Request.Builder =
        Request.Builder().url(connection.address.toHttpUrl().newBuilder().addPathSegments(path).build())
            .header("Authorization", "Bearer ${connection.token}")

    private suspend inline fun <reified T> Response.shelfBody(allowConflict: Boolean = false): T {
        if (code == 401 || code == 403) throw SyncFailure(WebShelfProblem.Unauthorized)
        if (!isSuccessful && !(allowConflict && code == 409)) throw SyncFailure(WebShelfProblem.Unreachable)
        val output = ByteArrayOutputStream()
        body.byteStream().copyBoundedTo(output, 32L shl 20)
        return json.decodeFromString(output.toString(Charsets.UTF_8.name()))
    }

    private fun readJournal(): ShelfJournal = journal ?: try {
        json.decodeFromString<ShelfJournal>(file.readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        ShelfJournal()
    }.also { journal = it }

    private fun writeJournal(value: ShelfJournal) {
        if (value == journal) return
        val data = json.encodeToString(value).encodeToByteArray()
        val output = file.startWrite()
        try {
            output.write(data)
            file.finishWrite(output)
            journal = value
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private suspend fun reportStatus(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            _status.value = _status.value.copy(syncing = false)
            throw cancelled
        } catch (error: Exception) {
            _status.value = _status.value.copy(
                syncing = false, problem = (error as? SyncFailure)?.problem ?: WebShelfProblem.Unreachable,
            )
        }
    }

    @Serializable
    private data class Changes(val changes: List<WebShelfRecord>)

    @Serializable
    private data class BookOrderUpdate(val books: List<String>)

    private class SyncFailure(val problem: WebShelfProblem) : IOException()

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val jsonType = "application/json".toMediaType()
        val tokenPattern = Regex("[A-Za-z0-9_-]{32,128}")
        const val bookOrderLimit = 12_000
        val nativeShelfOrder = compareBy<Book> { it.order }.thenBy { it.bookUrl }
    }
}

private fun Long.isGroupFlag(): Boolean = this != 0L && countOneBits() == 1

private fun String.isWebAddress(): Boolean {
    val address = substringBefore(",{").toHttpUrlOrNull()
    return address != null && address.username.isEmpty() && address.password.isEmpty()
}

internal fun isPrivateOrLoopbackHost(host: String): Boolean {
    val clean = host.trim().lowercase().removePrefix("[").removeSuffix("]")
    if (clean == "localhost" || clean == "127.0.0.1" || clean == "::1" || clean.endsWith(".local")) return true
    val parts = clean.split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
        val a = parts[0].toInt()
        val b = parts[1].toInt()
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
    }
    return false
}

internal fun normalizeServiceBaseUrl(raw: String): String? {
    val url = raw.trim().toHttpUrlOrNull() ?: return null
    if (!url.isHttps && !isPrivateOrLoopbackHost(url.host)) return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    if (url.pathSegments.any { it == "." || it == ".." }) return null
    val normalizedPath = if (url.encodedPath.endsWith("/")) url.encodedPath else "${url.encodedPath}/"
    return url.newBuilder().encodedPath(normalizedPath).build().toString()
}

internal fun Iterable<BookGroup>.webShelfPrivateMask(): Long =
    filter { it.isPrivate && it.groupId.isGroupFlag() }.fold(0L) { mask, group -> mask or group.groupId }

internal fun Book.canShareWithWeb(privateMask: Long): Boolean = !isPrivate && (group and privateMask) == 0L &&
    !isLocal && (type and (BookType.image or BookType.audio or BookType.video or BookType.webFile)) == 0 &&
    bookUrl.isWebAddress() && name.isNotBlank() && origin.isNotBlank()

/** Shared membership adds books. Native book details and reading state belong to the local engine. */
internal fun mergeWebShelfBook(existing: Book?, entry: WebShelfBook, managedMask: Long, group: Long): Book {
    val book = existing ?: Book(
        bookUrl = entry.bookUrl, origin = entry.origin, name = entry.name, author = entry.author,
        originName = entry.originName, tocUrl = entry.tocUrl, coverUrl = entry.coverUrl.ifBlank { null },
        intro = entry.intro.ifBlank { null }, kind = entry.kind.ifBlank { null },
    )
    return book.copy(
        type = (book.type and BookType.notShelf.inv()) or BookType.text,
        group = (book.group and managedMask.inv()) or group,
    )
}
