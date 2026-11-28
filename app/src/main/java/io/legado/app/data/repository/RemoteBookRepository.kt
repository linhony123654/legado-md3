package io.legado.app.data.repository

import io.legado.app.constant.AppConst
import io.legado.app.constant.BookType
import io.legado.app.constant.PreferKey
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.Server
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.settings.S3Container
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.getRemoteUrl
import io.legado.app.help.book.isLocal
import io.legado.app.help.config.AppConfigStore
import io.legado.app.lib.webdav.Authorization
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.CustomUrl
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.remote.RemoteBook
import io.legado.app.model.remote.RemoteBookManager
import io.legado.app.model.remote.RemoteBookS3
import io.legado.app.model.remote.RemoteBookWebDav
import androidx.room.invalidationTrackerFlow
import io.legado.app.utils.isContentScheme
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

class RemoteBookRepository(
    private val appDb: AppDatabase,
    private val backupSettings: BackupSettingsGateway,
) {

    suspend fun getWebDav(book: Book): RemoteBookWebDav? {
        val remoteUrl = book.getRemoteUrl()
        val serverId = remoteUrl?.let { AnalyzeUrl(it).serverID }

        if (serverId != null && serverId != AppConst.DEFAULT_WEBDAV_ID) {
            appDb.serverDao.get(serverId)?.getWebDavConfig()?.let {
                return RemoteBookWebDav(it.url, Authorization(it), serverId)
            }
        }

        val currentServerId = AppConfigStore.getLong(PreferKey.remoteServerId)
            ?: AppConst.DEFAULT_WEBDAV_ID
        if (currentServerId != AppConst.DEFAULT_WEBDAV_ID) {
            appDb.serverDao.get(currentServerId)?.getWebDavConfig()?.let {
                return RemoteBookWebDav(it.url, Authorization(it), currentServerId)
            }
        }

        return AppWebDav.defaultBookWebDav
    }

    suspend fun refreshLocalBook(book: Book): Boolean {
        if (!book.isLocal) return false
        val remoteUrl = book.getRemoteUrl() ?: return false
        val webDav = getWebDav(book) ?: throw NoStackTraceException("webDav没有配置")
        val remoteBook = webDav.getRemoteBook(remoteUrl)
        if (remoteBook == null) {
            book.origin = BookType.localTag
            return true
        }
        if (remoteBook.lastModify > book.lastCheckTime) {
            val uri = webDav.downloadRemoteBook(remoteBook)
            book.bookUrl = if (uri.isContentScheme()) uri.toString() else uri.path!!
            book.lastCheckTime = remoteBook.lastModify
            return true
        }
        return false
    }

    suspend fun syncBookFromRemote(book: Book): Book {
        val remoteUrl = book.getRemoteUrl() ?: throw NoStackTraceException("不是远程书籍")
        val webDav = getWebDav(book) ?: throw NoStackTraceException("webDav没有配置")
        val remoteBook =
            webDav.getRemoteBook(remoteUrl) ?: throw NoStackTraceException("远程文件不存在")
        val downloadBookUri = webDav.downloadRemoteBook(remoteBook)
        val importedBooks = LocalBook.importFiles(downloadBookUri)
        val newBook = importedBooks.firstOrNull() ?: throw NoStackTraceException("导入失败")
        newBook.durChapterIndex = book.durChapterIndex
        newBook.durChapterPos = book.durChapterPos
        newBook.order = book.order
        newBook.group = book.group
        return newBook
    }

    suspend fun uploadBook(book: Book) {
        val currentServerId = AppConfigStore.getLong(PreferKey.remoteServerId)
            ?: AppConst.DEFAULT_WEBDAV_ID
        val server = if (currentServerId != AppConst.DEFAULT_WEBDAV_ID) {
            appDb.serverDao.get(currentServerId)
        } else null
        if (server?.type == Server.TYPE.S3) {
            val manager = openLibrary(server) ?: throw NoStackTraceException("未配置S3书库")
            manager.upload(book)
            book.lastCheckTime = System.currentTimeMillis()
            return
        }
        val webDav = getWebDav(book) ?: throw NoStackTraceException("未配置webDav")
        webDav.upload(book)
        book.lastCheckTime = System.currentTimeMillis()
    }

    fun openLibrary(server: Server?): RemoteBookManager? = when (server?.type) {
        null -> AppWebDav.defaultBookWebDav
        Server.TYPE.WEBDAV -> server.getWebDavConfig()?.let {
            RemoteBookWebDav(it.url, Authorization(it), server.id)
        }
        Server.TYPE.S3 -> RemoteBookS3(s3LibraryContainer(server), server.id)
    }

    fun flowS3Containers(): Flow<List<Pair<String, String>>> = backupSettings.settings.map { settings ->
        settings.cloud.containers.filter { it.enabled }.map { it.id to it.name.ifBlank { it.bucket } }
    }.distinctUntilChanged()

    private fun s3LibraryContainer(server: Server): S3Container {
        val config = requireNotNull(server.getS3Config()) { "Select an S3 container" }
        val container = requireNotNull(backupSettings.currentSettings.cloud.containers.firstOrNull {
            it.enabled && it.id == config.containerId
        }) { "The S3 container is missing or disabled" }
        val folder = config.folder.trim().trim('/')
        require(folder.isEmpty() || folder.split('/').none { segment ->
            segment.isEmpty() || segment == "." || segment == ".." || segment.any { it == '\\' || it.isISOControl() }
        }) { "Invalid S3 library folder" }
        val base = container.prefix.trim().trim('/')
        val merged = listOf(base, folder).filter(String::isNotEmpty).joinToString("/")
        return container.copy(prefix = merged)
    }

    suspend fun loadBooks(
        manager: RemoteBookManager,
        path: String?
    ): List<RemoteBook> {
        return manager.getRemoteBookList(path ?: manager.rootBookUrl)
    }

    suspend fun importRemoteBookToShelf(manager: RemoteBookManager, remoteBook: RemoteBook): Book? {
        val downloadBookUri = manager.downloadRemoteBook(remoteBook)
        val books = LocalBook.importFiles(downloadBookUri)
        if (manager is RemoteBookWebDav) {
            val origin = BookType.webDavTag + CustomUrl(remoteBook.path)
                .putAttribute("serverID", manager.serverID).toString()
            books.forEach { book ->
                book.origin = origin
                book.save()
            }
        }
        return books.firstOrNull()
    }

    suspend fun getLocalBook(bookUrl: String): Book? = appDb.bookDao.getBook(bookUrl)

    // 查询前防抖（同 BookImportRepository.flowLocalBooks 的说明）
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    fun flowLocalBooks(): Flow<List<Book>> {
        return appDb.invalidationTrackerFlow("books")
            .onStart { emit(emptySet()) }
            .debounceSkippingFirst(SHELF_INVALIDATE_DEBOUNCE_MS)
            .mapLatest { appDb.bookDao.getLocal() }
    }

    fun flowServers(): Flow<List<Server>> {
        return appDb.serverDao.observeAll()
    }

    suspend fun getServer(id: Long): Server? {
        return appDb.serverDao.get(id)
    }

    suspend fun saveServer(server: Server) {
        if (server.type == Server.TYPE.S3) s3LibraryContainer(server)
        appDb.serverDao.insert(server)
    }

    suspend fun deleteServer(server: Server) {
        appDb.serverDao.delete(server)
    }

}
