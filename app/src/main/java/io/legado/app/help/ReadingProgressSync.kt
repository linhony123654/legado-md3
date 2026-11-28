package io.legado.app.help

import android.content.Context
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress
import io.legado.app.domain.gateway.ReadingProgressGateway
import io.legado.app.domain.model.ReadingProgressCheckpoint
import io.legado.app.domain.model.ReadingProgressResume
import io.legado.app.domain.model.ReadingProgressSample
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.service.ReadingProgressSyncJobService
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.util.concurrent.atomic.AtomicBoolean

/** Queues immutable reader snapshots before requesting a network flush. */
object ReadingProgressSync {
    private val gateway get() = GlobalContext.getOrNull()?.getOrNull<ReadingProgressGateway>()
    private val scope = CoroutineScope(IO + SupervisorJob())
    private val localRequests = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val flushRequests = Channel<Unit>(Channel.CONFLATED)
    private val started = AtomicBoolean(false)
    @Volatile
    private var appContext: Context? = null

    init {
        scope.launch {
            for (request in localRequests) safely { request() }
        }
        scope.launch {
            for (ignored in flushRequests) {
                if (NetworkUtils.isAvailable()) {
                    safely { gateway?.flush() }
                } else {
                    appContext?.let { ReadingProgressSyncJobService.schedule(it) }
                }
            }
        }
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!started.compareAndSet(false, true)) return
        val network = NetworkChangedListener(ctx)
        network.onNetworkChanged = { requestFlush() }
        scope.launch {
            LifecycleHelp.appVisible.collect { visible ->
                if (visible) {
                    network.register()
                    requestFlush()
                } else {
                    network.unRegister()
                    if (gateway?.isConfigured == true) {
                        ReadingProgressSyncJobService.schedule(ctx)
                    }
                }
            }
        }
    }

    fun capture(book: Book, progress: BookProgress = BookProgress(book)): ReadingProgressSample? {
        if (book.isImage || book.isAudio) return null
        return gateway?.capture(book.bookUrl, progress.toReadingProgress())
    }

    fun record(sample: ReadingProgressSample?) {
        if (sample != null) {
            localRequests.trySend {
                gateway?.stage(sample)
                if (!NetworkUtils.isAvailable()) {
                    appContext?.let { ReadingProgressSyncJobService.schedule(it) }
                }
            }
        }
    }

    fun requestFlush() {
        localRequests.trySend { flushRequests.trySend(Unit) }
    }

    suspend fun resume(book: Book, local: BookProgress) =
        gateway?.resume(book.bookUrl, local.toReadingProgress())

    fun isCurrentResume(resume: ReadingProgressResume): Boolean = gateway?.isCurrentResume(resume) == true

    suspend fun acceptResume(local: BookProgress, head: ReadingProgressCheckpoint) {
        gateway?.acceptResume(local.toReadingProgress(), head)
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.put("处理待同步阅读进度失败", error)
        }
    }
}
