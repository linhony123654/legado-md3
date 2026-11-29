package io.legado.app.data.repository

import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.ReadingProgressGateway
import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.model.ReadingProgressCheckpoint
import io.legado.app.domain.model.ReadingProgressResume
import io.legado.app.domain.model.ReadingProgressSample
import io.legado.app.domain.model.ReadingProgressSyncState
import io.legado.app.domain.model.comparePosition
import io.legado.app.domain.model.samePositionAs
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.model.settings.CloudStorageType
import io.legado.app.help.AppWebDav
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.ByteString.Companion.encodeUtf8
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal class CloudReadingProgressRepository(
    private val settings: BackupSettingsGateway,
    private val storage: CloudStorageRepository,
    private val books: BookRepository,
    private val queue: ReadingProgressQueue,
) : ReadingProgressGateway {
    private val writes = Mutex()
    private val adoptionTimes = ConcurrentHashMap<String, Long>()
    private val overwrites = ConcurrentHashMap<String, Overwrite>()
    private val observationOrder = AtomicLong()
    private val cloud = MutableStateFlow<Map<String, Observation>>(emptyMap())

    override val isConfigured: Boolean
        get() = destination(settings.currentSettings) != null

    override val isConfiguredFlow = settings.settings.map { destination(it) != null }.distinctUntilChanged()

    override suspend fun ensureConfigured() {
        if (isConfigured && settings.currentSettings.cloud.type == CloudStorageType.WEBDAV) {
            AppWebDav.ensureConfigured()
        }
    }

    override fun capture(bookUrl: String, progress: ReadingProgress): ReadingProgressSample? {
        if (!progress.isValidProgress()) return null
        val destination = destination(settings.currentSettings) ?: return null
        return ReadingProgressSample(destination, bookUrl, progress, System.nanoTime())
    }

    override suspend fun stage(sample: ReadingProgressSample) {
        val progress = withChapterTitle(sample.bookUrl, sample.progress)
        val key = key(sample.destination, progress.name, progress.author)
        queue.update(key) { state ->
            val pending = state.pending
            val overwrite = overwrites[key]?.takeIf {
                state.generation != it.generation && sample.capturedAt >= it.startedAt
            }
            when {
                overwrite != null -> state.copy(
                    duringOverwrite = furthest(
                        state.duringOverwrite, PendingReadingProgress(sample.bookUrl, progress, overwrite.generation),
                    ),
                    initialized = true,
                )
                adoptionTimes[key]?.let { sample.capturedAt < it } == true ->
                    state.copy(recoverable = state.recoverable ?: progress, initialized = true)
                pending == null && state.settled?.let {
                    it.samePositionAs(progress) && it.durChapterTitle == progress.durChapterTitle
                } == true -> state
                else -> state.copy(
                    pending = furthest(pending, PendingReadingProgress(sample.bookUrl, progress, state.generation)),
                    recoverable = pending?.takeIf { it.bookUrl != sample.bookUrl }?.progress ?: state.recoverable,
                    initialized = true,
                )
            }
        }
    }

    private fun furthest(previous: PendingReadingProgress?, next: PendingReadingProgress): PendingReadingProgress =
        if (previous != null && previous.bookUrl == next.bookUrl && previous.generation == next.generation &&
            previous.progress.comparePosition(next.progress) >= 0) previous else next

    override suspend fun flush(name: String?, author: String?) = writes.withLock {
        val config = settings.currentSettings
        val destination = destination(config) ?: return@withLock
        val requestedKey = if (name != null && author != null) key(destination, name, author) else null
        for ((key, state) in queue.entries.first()) {
            if (!key.startsWith("$destination/") || requestedKey != null && requestedKey != key) continue
            val queued = state.pending ?: state.duringOverwrite ?: continue
            if (overwrites.containsKey(key)) continue
            if (destination(settings.currentSettings) != destination) return@withLock
            try {
                state.duringOverwrite?.let { finishInterruptedOverwrite(config, key, it) }
                val pending = queue.get(key).pending ?: continue
                val progress = pending.progress
                if (!matchesCatalogue(pending.bookUrl, progress)) {
                    reportIssue(key, ReadingProgressSyncState.Issue.DIFFERENT_CATALOGUE)
                    continue
                }
                val result = commit(
                    config,
                    ReadingProgressCheckpoint(progress, System.currentTimeMillis(), deviceName(config), pending.generation),
                    matchesCatalogue = { matchesCatalogue(pending.bookUrl, it) },
                )
                observeHead(key, result.head, if (result.outcome == ProgressMerge.Outcome.DIFFERENT_CATALOGUE)
                    ReadingProgressSyncState.Issue.DIFFERENT_CATALOGUE else null)
                if (result.outcome == ProgressMerge.Outcome.DIFFERENT_CATALOGUE) continue
                queue.update(key) { current ->
                    if (current.pending != pending) current
                    else current.copy(
                        pending = null,
                        settled = progress,
                        recoverable = if (result.outcome == ProgressMerge.Outcome.GENERATION_CHANGED)
                            progress else current.recoverable,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                reportIssue(key, error.syncIssue())
                AppLog.put("同步阅读进度失败《${queued.progress.name}》", error)
                if (error is ConnectException || error is UnknownHostException || error is SocketTimeoutException) break
            }
        }
    }

    override suspend fun resume(bookUrl: String, local: ReadingProgress): ReadingProgressResume? {
        val config = settings.currentSettings
        val destination = destination(config) ?: return null
        val key = key(destination, local.name, local.author)
        val order = observationOrder.incrementAndGet()
        val head = readHead(config, local.name, local.author)
        if (destination(settings.currentSettings) != destination) return null
        val comparable = head == null || matchesCatalogue(bookUrl, head.progress)
        val issue = if (!comparable) ReadingProgressSyncState.Issue.DIFFERENT_CATALOGUE else null
        if (!observeHead(key, head, issue, order, keepWriteErrors = true)) return null
        val known = queue.get(key)
        val replaced = head?.generation != null && head.generation != known.generation
        if (!known.initialized) {
            val snapshot = withChapterTitle(bookUrl, local)
            val initial = if (comparable && !replaced && (head == null || local.comparePosition(head.progress) > 0) &&
                (local.durChapterIndex > 0 || local.durChapterPos > 0) && matchesCatalogue(bookUrl, snapshot)
            ) PendingReadingProgress(bookUrl, snapshot, known.generation) else null
            queue.update(key) { state ->
                if (state.initialized || cloud.value[key]?.order != order) state
                else state.copy(initialized = true, pending = initial)
            }
        }
        if (!comparable || head == null) return null
        return ReadingProgressResume(head, replaced, destination)
            .takeIf { replaced || head.progress.comparePosition(local) > 0 }
    }

    override fun isCurrentResume(resume: ReadingProgressResume): Boolean {
        if (destination(settings.currentSettings) != resume.destination) return false
        val progress = resume.checkpoint.progress
        return cloud.value[key(resume.destination, progress.name, progress.author)]?.head == resume.checkpoint
    }

    override suspend fun acceptResume(local: ReadingProgress, checkpoint: ReadingProgressCheckpoint) {
        val destination = destination(settings.currentSettings) ?: return
        val key = key(destination, local.name, local.author)
        if (cloud.value[key]?.head != checkpoint) return
        adopt(key, local, checkpoint)
    }

    override suspend fun overwrite(bookUrl: String, progress: ReadingProgress): Long? {
        val config = settings.currentSettings
        val destination = destination(config) ?: return null
        val key = key(destination, progress.name, progress.author)
        val request = Overwrite(UUID.randomUUID().toString(), System.nanoTime())
        if (overwrites.putIfAbsent(key, request) != null) return null
        try {
            return writes.withLock {
                if (destination(settings.currentSettings) != destination) return@withLock null
                val normalized = withChapterTitle(bookUrl, progress)
                require(matchesCatalogue(bookUrl, normalized)) { "Invalid reading position" }
                val head = ReadingProgressCheckpoint(
                    normalized, System.currentTimeMillis(), deviceName(config), request.generation,
                )
                commit(config, head, overwrite = true)
                observeHead(key, head)
                adopt(key, progress, head, request.startedAt)
                head.syncedAt
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportIssue(key, error.syncIssue())
            throw error
        } finally {
            overwrites.remove(key, request)
        }
    }

    private suspend fun finishInterruptedOverwrite(config: BackupSettings, key: String, sample: PendingReadingProgress) {
        val progress = sample.progress
        val head = readHead(config, progress.name, progress.author)
        if (head != null && head.generation == sample.generation) {
            observeHead(key, head)
            adopt(key, head.progress, head)
        } else {
            queue.update(key) { state ->
                if (state.duringOverwrite != sample) state
                else state.copy(
                    pending = furthest(state.pending, sample.copy(generation = state.generation)),
                    duringOverwrite = null,
                )
            }
        }
    }

    private suspend fun adopt(
        key: String,
        local: ReadingProgress,
        checkpoint: ReadingProgressCheckpoint,
        startedAt: Long = System.nanoTime(),
    ) {
        queue.update(key) { state ->
            if (state.generation == checkpoint.generation) state
            else {
                adoptionTimes[key] = startedAt
                val newer = state.duringOverwrite?.takeIf { it.generation == checkpoint.generation }
                state.copy(
                    generation = checkpoint.generation,
                    pending = newer,
                    duringOverwrite = null,
                    settled = checkpoint.progress,
                    recoverable = state.pending?.progress?.takeUnless { it.samePositionAs(checkpoint.progress) }
                        ?: state.recoverable ?: local.takeUnless { it.samePositionAs(checkpoint.progress) },
                    initialized = true,
                )
            }
        }
    }

    override fun observe(name: String, author: String) = combine(
        settings.settings.map(::destination).distinctUntilChanged(), queue.entries, cloud,
    ) { destination, entries, observed ->
        val key = destination?.let { key(it, name, author) }
        val local = entries[key]
        val remote = observed[key]
        ReadingProgressSyncState(
            remote?.head, (local?.duringOverwrite ?: local?.pending)?.progress, local?.recoverable, remote?.issue,
        )
    }.distinctUntilChanged()

    override suspend fun getProgress(name: String, author: String): ReadingProgress? {
        val config = settings.currentSettings
        if (destination(config) == null) return null
        return readHead(config, name, author)?.progress
    }

    // The manga reader still uploads directly, using the same conditional merge.
    override suspend fun uploadProgress(progress: ReadingProgress): Long? = writes.withLock {
        val config = settings.currentSettings
        if (destination(config) == null || !progress.isValidProgress()) return@withLock null
        val checkpoint = ReadingProgressCheckpoint(progress, System.currentTimeMillis(), deviceName(config))
        val result = commit(config, checkpoint)
        if (result.outcome == ProgressMerge.Outcome.WRITTEN || result.outcome == ProgressMerge.Outcome.KEPT)
            checkpoint.syncedAt else null
    }

    override suspend fun history(name: String, author: String): List<ReadingProgressCheckpoint> {
        val config = settings.currentSettings
        val destination = destination(config) ?: throw IOException("Configure reading progress sync first")
        val key = key(destination, name, author)
        val order = observationOrder.incrementAndGet()
        if (config.cloud.type == CloudStorageType.WEBDAV) {
            val head = legacyFile(config, name, author).head()
            val entries = archive(config).history(name, author, head)
            observeHead(key, head, order = order, keepWriteErrors = true)
            return entries
        }
        return archive(config).history(name, author).also { entries ->
            observeHead(key, entries.firstOrNull(), order = order, keepWriteErrors = true)
        }
    }

    override suspend fun clearHistory(name: String, author: String) {
        val config = settings.currentSettings
        if (destination(config) == null) throw IOException("Configure reading progress sync first")
        if (config.cloud.type == CloudStorageType.WEBDAV) {
            archive(config).clearHistory(name, author, clearLatest = true)
        } else {
            archive(config).clearHistory(name, author)
        }
    }

    private suspend fun readHead(config: BackupSettings, name: String, author: String): ReadingProgressCheckpoint? =
        when (config.cloud.type) {
            CloudStorageType.WEBDAV -> legacyFile(config, name, author).head()
            CloudStorageType.S3 -> archive(config).head(name, author)
        }

    private suspend fun commit(
        config: BackupSettings,
        checkpoint: ReadingProgressCheckpoint,
        overwrite: Boolean = false,
        matchesCatalogue: suspend (ReadingProgress) -> Boolean = { true },
    ): ProgressMerge {
        if (config.cloud.type == CloudStorageType.S3) {
            return archive(config).save(checkpoint, overwrite, matchesCatalogue)
        }
        val progress = checkpoint.progress
        return legacyFile(config, progress.name, progress.author).save(checkpoint, overwrite, matchesCatalogue) { previous ->
            // Preserve the old flat record before replacing it, including when the next request fails.
            archive(config).rememberWebDavHead(previous)
        }
    }

    private suspend fun withChapterTitle(bookUrl: String, progress: ReadingProgress): ReadingProgress {
        val title = books.getChapter(bookUrl, progress.durChapterIndex)?.title ?: return progress
        if (!progress.durChapterTitle.isNullOrBlank() && !matchesCatalogue(bookUrl, progress)) return progress
        return progress.copy(durChapterTitle = title)
    }

    private suspend fun matchesCatalogue(bookUrl: String, progress: ReadingProgress): Boolean {
        val title = progress.durChapterTitle?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val book = books.getBook(bookUrl) ?: return false
        if (book.name != progress.name || book.author != progress.author) return false
        val chapter = books.getChapter(bookUrl, progress.durChapterIndex) ?: return false
        return chapter.title.trim() == title
    }

    private fun archive(config: BackupSettings) = ReadingProgressArchive(
        storage.progressBackend(config) ?: throw IOException("Configure cloud storage first"),
        allowWeakEtag = config.cloud.type == CloudStorageType.WEBDAV && config.cloud.allowWeakWebDavEtag,
    )

    private fun legacyFile(config: BackupSettings, name: String, author: String) =
        WebDavReadingProgressFile(
            storage.legacyProgressBackend(config),
            name,
            author,
            allowWeakEtag = config.cloud.allowWeakWebDavEtag,
        )

    private fun destination(config: BackupSettings): String? {
        if (!config.syncBookProgress) return null
        val address = when (config.cloud.type) {
            CloudStorageType.S3 -> config.cloud.defaultContainer?.let {
                listOf(it.endpoint, it.bucket, it.prefix, it.pathStyle.toString())
            }
            CloudStorageType.WEBDAV -> if (config.webDavAccount.isNotBlank() && config.webDavPassword.isNotEmpty())
                listOf(AppWebDav.rootUrl(config), config.webDavAccount) else null
        } ?: return null
        return (listOf(config.cloud.type.name) + address).joinToString("") { "${it.length}:$it" }
            .encodeUtf8().sha256().hex()
    }

    private fun key(destination: String, name: String, author: String): String =
        "$destination/${readingBookKey(name, author)}"

    private fun deviceName(config: BackupSettings): String? = config.webDavDeviceName.trim().ifBlank { null }

    private fun observeHead(
        key: String,
        head: ReadingProgressCheckpoint?,
        issue: ReadingProgressSyncState.Issue? = null,
        order: Long = observationOrder.incrementAndGet(),
        keepWriteErrors: Boolean = false,
    ): Boolean {
        cloud.update { observed ->
            val recent = observed[key]
            if (recent != null && recent.order > order) observed
            else {
                val lastWriteError = recent?.issue?.takeIf {
                    keepWriteErrors && it != ReadingProgressSyncState.Issue.DIFFERENT_CATALOGUE
                }
                observed + (key to Observation(order, head, issue ?: lastWriteError))
            }
        }
        return cloud.value[key]?.order == order
    }

    private fun reportIssue(key: String, issue: ReadingProgressSyncState.Issue) {
        cloud.update { it + (key to (it[key] ?: Observation()).copy(issue = issue)) }
    }

    private fun Exception.syncIssue() = if (this is ProgressVersionException) ReadingProgressSyncState.Issue.VERSION_CHECK
        else ReadingProgressSyncState.Issue.NETWORK

    private data class Overwrite(val generation: String, val startedAt: Long)

    private data class Observation(
        val order: Long = 0,
        val head: ReadingProgressCheckpoint? = null,
        val issue: ReadingProgressSyncState.Issue? = null,
    )
}
