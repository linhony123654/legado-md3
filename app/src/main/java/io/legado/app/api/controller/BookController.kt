package io.legado.app.api.controller

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.room.withTransaction
import androidx.core.graphics.drawable.toBitmap
import com.bumptech.glide.Glide
import com.google.gson.JsonParser
import io.legado.app.R
import io.legado.app.web.WebProgressSessions
import io.legado.app.api.ReturnData
import io.legado.app.api.ReaderWebChapter
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.feature.reader.core.source.ReaderChapterSourceParser
import io.legado.app.feature.reader.platform.AndroidReaderHtmlSemanticTextResolver
import io.legado.app.help.readaloud.cast.CastAssignmentStore
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress
import io.legado.app.help.ReadingProgressSync
import io.legado.app.help.CacheManager
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalManga
import io.legado.app.domain.gateway.BookshelfSettingsGateway
import io.legado.app.help.glide.ImageLoader
import io.legado.app.model.BookCover
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.GSON
import io.legado.app.utils.cnCompare
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isDataUrl
import io.legado.app.utils.stackTraceStr
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import splitties.init.appCtx
import org.koin.core.context.GlobalContext
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

object BookController {

    private val bookshelfGateway by lazy { GlobalContext.get().get<BookshelfSettingsGateway>() }

    private val defaultCoverCache by lazy { WeakHashMap<Drawable, Bitmap>() }

    /**
     * 书架所有书籍
     */
    fun getBookshelf(parameters: Map<String, List<String>>): ReturnData {
        val allBooks = appDb.bookDao.webShelf
        val books = if (parameters["source"]?.firstOrNull() == "legado-reader") {
            // 插件 1.5.1 用 author#name 构建 Map，重复键会使整个书架加载失败。
            allBooks.sortedByDescending { it.durChapterTime }
                .distinctBy { "${it.author}#${it.name}" }
        } else {
            allBooks
        }
        val returnData = ReturnData()
        return if (books.isEmpty()) {
            returnData.setErrorMsg("还没有添加小说")
        } else {
            val data = when (bookshelfGateway.currentSettings.bookshelfSort) {
                1 -> books.sortedByDescending { it.latestChapterTime }
                2 -> books.sortedWith { o1, o2 ->
                    o1.name.cnCompare(o2.name)
                }

                3 -> books.sortedBy { it.order }
                else -> books.sortedByDescending { it.durChapterTime }
            }
            returnData.setData(data)
        }
    }

    /**
     * 获取封面
     */
    fun getCover(parameters: Map<String, List<String>>): ReturnData {
        val returnData = ReturnData()
        val coverPath = parameters["path"]?.firstOrNull()?.takeIf {
            it.isAbsUrl() || it.isDataUrl() || appDb.bookDao.hasWebCover(it)
        }
        val ftBitmap = ImageLoader.loadBitmap(appCtx, coverPath)
            .override(84, 112)
            .centerCrop()
            .submit()
        return try {
            returnData.setData(ftBitmap.get(3, TimeUnit.SECONDS))
        } catch (e: Exception) {
            try {
                val defaultBitmap = defaultCoverCache.getOrPut(BookCover.defaultDrawable) {
                    Glide.with(appCtx)
                        .asBitmap()
                        .load(BookCover.defaultDrawable.toBitmap())
                        .override(84, 112)
                        .centerCrop()
                        .submit()
                        .get()
                }
                returnData.setData(defaultBitmap)
            } catch (e: Exception) {
                returnData.setErrorMsg(e.localizedMessage ?: "getCover error")
            }
        }
    }

    /**
     * 获取正文图片
     */
    fun getImg(parameters: Map<String, List<String>>): ReturnData {
        val returnData = ReturnData()
        val bookUrl = parameters["url"]?.firstOrNull()
            ?: return returnData.setErrorMsg("bookUrl为空")
        val src = parameters["path"]?.firstOrNull()
            ?: return returnData.setErrorMsg("图片链接为空")
        val width = parameters["width"]?.firstOrNull()?.toInt() ?: 640
        val book = appDb.bookDao.getWebBook(bookUrl) ?: return returnData.setErrorMsg("未找到")
        val source = appDb.bookSourceDao.getBookSource(book.origin)
        val bitmap = runBlocking {
            ImageProvider.cacheImage(book, src, source)
            ImageProvider.getImage(book, src, width)
        }
        return returnData.setData(bitmap)
    }

    /**
     * 更新目录
     */
    fun refreshToc(parameters: Map<String, List<String>>): ReturnData {
        val returnData = ReturnData()
        try {
            val bookUrl = parameters["url"]?.firstOrNull()
            if (bookUrl.isNullOrEmpty()) {
                return returnData.setErrorMsg("参数url不能为空，请指定书籍地址")
            }
            val book = appDb.bookDao.getWebBook(bookUrl)
                ?: return returnData.setErrorMsg("未在数据库找到对应书籍，请先添加")
            val toc = if (book.isLocal) {
                LocalBook.getChapterList(book)
            } else {
                val bookSource = appDb.bookSourceDao.getBookSource(book.origin)
                    ?: return returnData.setErrorMsg("未找到对应书源,请换源")
                runBlocking {
                    if (book.tocUrl.isBlank()) {
                        WebBook.getBookInfoAwait(bookSource, book)
                    }
                    WebBook.getChapterListAwait(bookSource, book).getOrThrow()
                }
            }
            appDb.runInTransaction {
                val current = appDb.bookDao.getWebBook(bookUrl) ?: error("未找到")
                book.group = current.group
                appDb.bookChapterDao.delByBook(book.bookUrl)
                appDb.bookChapterDao.insert(*toc.toTypedArray())
                appDb.bookDao.update(book)
            }
            return returnData.setData(toc)
        } catch (e: Exception) {
            return returnData.setErrorMsg(e.localizedMessage ?: "refresh toc error")
        }
    }

    /**
     * 获取目录
     */
    fun getChapterList(parameters: Map<String, List<String>>): ReturnData {
        val bookUrl = parameters["url"]?.firstOrNull()
        val returnData = ReturnData()
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("参数url不能为空，请指定书籍地址")
        }
        if (appDb.bookDao.getWebBook(bookUrl) == null) return returnData.setErrorMsg("未找到")
        val chapterList = appDb.bookChapterDao.getChapterList(bookUrl)
        if (chapterList.isEmpty()) {
            return refreshToc(parameters)
        }
        return returnData.setData(chapterList)
    }

    /**
     * 获取正文
     */
    fun getBookContent(parameters: Map<String, List<String>>): ReturnData {
        val bookUrl = parameters["url"]?.firstOrNull()
        val index = parameters["index"]?.firstOrNull()?.toInt()
        val returnData = ReturnData()
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("参数url不能为空，请指定书籍地址")
        }
        if (index == null) {
            return returnData.setErrorMsg("参数index不能为空, 请指定目录序号")
        }
        val book = appDb.bookDao.getWebBook(bookUrl) ?: return returnData.setErrorMsg("未找到")
        if (book.isLocalManga) {
            return returnData.setErrorMsg(appCtx.getString(R.string.local_manga_requires_reader))
        }
        val chapter = runBlocking {
            var chapter = appDb.bookChapterDao.getChapter(bookUrl, index)
            var wait = 0
            while (chapter == null && wait < 30) {
                delay(1000)
                chapter = appDb.bookChapterDao.getChapter(bookUrl, index)
                wait++
            }
            chapter
        }
        if (chapter == null) {
            return returnData.setErrorMsg("未找到")
        }
        fun response(raw: String): ReturnData = runBlocking {
            val processor = ContentProcessor.get(book)
            val settings = processor.captureSettings()
            val processed = processor.getContent(book, chapter, raw, includeTitle = false,
                paragraphIndent = null, settings = settings)
            if (parameters["format"]?.firstOrNull() != "semantic") {
                return@runBlocking returnData.setData(processed.toString())
            }
            val labels = if (GlobalContext.get().get<ReadAloudSettingsGateway>().currentSettings.multiRoleCast) {
                CastAssignmentStore.labelsForChapter(book.bookUrl, chapter.index)
            } else emptyMap()
            val title = chapter.getDisplayTitle(processor.getTitleReplaceRules(),
                book.getUseReplaceRule(settings.replaceEnableDefault),
                chineseConverterType = settings.chineseConverterType)
            val source = ReaderChapterSourceParser.parse(chapter.index, title, processed.textList,
                false, settings.adaptSpecialStyle, AndroidReaderHtmlSemanticTextResolver, labels)
            returnData.setData(ReaderWebChapter.fromSource(source))
        }
        var content: String? = BookHelp.getContent(book, chapter)
        if (content != null) {
            return response(content)
        }
        val bookSource = appDb.bookSourceDao.getBookSource(book.origin)
            ?: return returnData.setErrorMsg("未找到书源")
        try {
            content = runBlocking { WebBook.getContentAwait(bookSource, book, chapter) }
            response(content)
        } catch (e: Exception) {
            returnData.setErrorMsg(e.stackTraceStr)
        }
        return returnData
    }

    /**
     * 保存书籍
     */
    suspend fun saveBook(postData: String?): ReturnData {
        val returnData = ReturnData()
        GSON.fromJsonObject<Book>(postData).getOrNull()?.let { book ->
            val syncProgress = appDb.withTransaction {
                val existing = appDb.bookDao.getBook(book.bookUrl)
                if (book.isPrivate || appDb.bookDao.containsPrivateGroup(book.group) ||
                    (existing != null && appDb.bookDao.privateFacts(existing.bookUrl).isPrivate) ||
                    (book.isLocal && existing?.isLocal != true)) {
                    return@withTransaction null
                }
                // The browser may retain a local cover, but cannot assign a new device file.
                val covers = listOfNotNull(book.coverUrl, book.customCoverUrl)
                if (covers.any { it.isNotBlank() && !it.isAbsUrl() && !it.isDataUrl() &&
                            it != existing?.coverUrl && it != existing?.customCoverUrl }) {
                    return@withTransaction null
                }
                book.save()
                // Native auto-group rules may have placed the saved book in a private group.
                existing != null && (existing.durChapterIndex != book.durChapterIndex ||
                    existing.durChapterPos != book.durChapterPos) && !appDb.bookDao.privateFacts(book.bookUrl).isPrivate
            } ?: return returnData.setErrorMsg("未找到")
            if (syncProgress) {
                ReadingProgressSync.record(ReadingProgressSync.capture(book))
                ReadingProgressSync.requestFlush()
            }
            return returnData.setData("")
        }
        return returnData.setErrorMsg("格式不对")
    }

    /**
     * 删除书籍
     */
    fun deleteBook(postData: String?): ReturnData {
        val returnData = ReturnData()
        GSON.fromJsonObject<Book>(postData).getOrNull()?.let { book ->
            return appDb.runInTransaction<ReturnData> {
                val current = appDb.bookDao.getWebBook(book.bookUrl)
                    ?: return@runInTransaction returnData.setErrorMsg("未找到")
                current.delete()
                returnData.setData("")
            }
        }
        return returnData.setErrorMsg("格式不对")
    }

    /**
     * 保存进度
     */
    suspend fun saveBookProgress(postData: String?): ReturnData = saveBookProgress(postData, null)

    internal suspend fun saveBookProgress(postData: String?, sessions: WebProgressSessions?): ReturnData {
        val returnData = ReturnData()
        val payload = runCatching { JsonParser.parseString(postData).asJsonObject }.getOrNull()
            ?: return returnData.setErrorMsg("格式不对")
        val identities = listOfNotNull(payload["url"], payload["bookUrl"])
        if (identities.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString || it.asString.isBlank() }) {
            return returnData.setErrorMsg("书籍地址无效")
        }
        val urls = identities.map { it.asString }.distinct()
        if (urls.size > 1) return returnData.setErrorMsg("书籍地址不一致")
        val url = urls.singleOrNull()
        if (listOf("name", "author").any { key ->
                payload.get(key)?.let { it.isJsonPrimitive && it.asJsonPrimitive.isString } != true
            }) return returnData.setErrorMsg("格式不对")
        val bookProgress = runCatching { GSON.fromJson(payload, BookProgress::class.java) }.getOrNull()
            ?: return returnData.setErrorMsg("格式不对")
        if (payload.has("progressSession") || payload.has("progressSequence")) {
            val token = payload["progressSession"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            val sequence = payload["progressSequence"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toLongOrNull()
            if (sessions == null || url == null || token == null || sequence == null || sequence !in 1..9007199254740991L) {
                return returnData.setErrorMsg("无效的进度顺序信息")
            }
            return sessions.apply(token, url, sequence) { committed -> persistWebProgress(bookProgress, url, committed) }
        }
        return persistWebProgress(bookProgress, url)
    }

    private suspend fun persistWebProgress(
        bookProgress: BookProgress,
        url: String?,
        committed: () -> Unit = {},
    ): ReturnData {
        val returnData = ReturnData()
        val saved = appDb.withTransaction {
            val book = if (url == null) {
                appDb.bookDao.getUniqueWebBook(bookProgress.name, bookProgress.author)
            } else {
                appDb.bookDao.getWebBook(url)
            }
            if (book == null || book.name != bookProgress.name || book.author != bookProgress.author) {
                return@withTransaction null
            }
            val moved = book.durChapterIndex != bookProgress.durChapterIndex ||
                book.durChapterPos != bookProgress.durChapterPos
            book.durChapterIndex = bookProgress.durChapterIndex
            book.durChapterPos = bookProgress.durChapterPos
            book.durChapterTitle = bookProgress.durChapterTitle
            book.durChapterTime = bookProgress.durChapterTime
            appDb.bookDao.update(book)
            book to moved
        } ?: return returnData.setErrorMsg("未找到")
        committed()
        val (book, moved) = saved
        if (moved) {
            ReadingProgressSync.record(ReadingProgressSync.capture(book, bookProgress))
            ReadingProgressSync.requestFlush()
        }
        if (ReadBook.book?.bookUrl == book.bookUrl) ReadBook.webBookProgress = bookProgress
        return returnData.setData("")
    }

    /**
     * 保存web阅读界面配置
     */
    fun saveWebReadConfig(postData: String?): ReturnData {
        val returnData = ReturnData()
        postData?.let {
            CacheManager.put("webReadConfig", postData)
        } ?: CacheManager.delete("webReadConfig")
        return returnData.setData("")
    }

    /**
     * 获取web阅读界面配置
     */
    fun getWebReadConfig(): ReturnData {
        val returnData = ReturnData()
        val data = CacheManager.get("webReadConfig")
            ?: return returnData.setErrorMsg("没有配置")
        return returnData.setData(data)
    }

}
