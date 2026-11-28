package io.legado.app.web

import android.graphics.Bitmap
import android.net.Uri
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.serialization.gson.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.utils.io.readAvailable
import io.legado.app.data.appDb
import io.legado.app.api.ReturnData
import io.legado.app.api.controller.BookController
import io.legado.app.api.controller.BookSourceController
import io.legado.app.api.controller.ReplaceRuleController
import io.legado.app.api.controller.RssSourceController
import io.legado.app.model.localBook.LocalBook
import io.legado.app.service.WebService
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.LogUtils
import io.legado.app.utils.stackTraceStr
import io.legado.app.web.socket.BookSearchWebSocket
import io.legado.app.web.socket.BookSourceDebugWebSocket
import io.legado.app.web.socket.RssSourceDebugWebSocket
import io.legado.app.web.utils.AssetsWeb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.ByteArrayOutputStream
import java.io.File

class KtorServer(private val port: Int) {
    private val access = WebAccessSession()
    private val progressSessions = WebProgressSessions()
    val password: String get() = access.password

    private var server: EmbeddedServer<*, *>? = null
    private var wsServer: EmbeddedServer<*, *>? = null
    private val assetsWeb = AssetsWeb("web")

    fun start() {
        server = embeddedServer(CIO, port = port) {
            install(IgnoreTrailingSlash)
            install(ContentNegotiation) {
                gson {
                    setLenient()
                }
            }
            requireWebAccess(access)

            routing {
                get("/webSocketTicket") {
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    respondReturnData(ReturnData().setData(access.issueSocketTicket()))
                }
                post("/saveBookSource") { handlePost { BookSourceController.saveSource(it) } }
                post("/saveBookSources") { handlePost { BookSourceController.saveSources(it) } }
                post("/deleteBookSources") { handlePost { BookSourceController.deleteSources(it) } }
                post("/saveBook") { handlePost { BookController.saveBook(it) } }
                post("/deleteBook") { handlePost { BookController.deleteBook(it) } }
                post("/saveBookProgress") { handlePost { BookController.saveBookProgress(it, progressSessions) } }
                post("/addLocalBook") { addLocalBook() }
                post("/saveReadConfig") { handlePost { BookController.saveWebReadConfig(it) } }
                post("/saveRssSource") { handlePost { RssSourceController.saveSource(it) } }
                post("/saveRssSources") { handlePost { RssSourceController.saveSources(it) } }
                post("/deleteRssSources") { handlePost { RssSourceController.deleteSources(it) } }
                post("/saveReplaceRule") { handlePost { ReplaceRuleController.saveRule(it) } }
                post("/deleteReplaceRule") { handlePost { ReplaceRuleController.delete(it) } }
                post("/testReplaceRule") { handlePost { ReplaceRuleController.testRule(it) } }

                get("/getBookSource") { handleGet { BookSourceController.getSource(it) } }
                get("/getBookSources") { handleGet { BookSourceController.sources } }
                get("/getBookshelf") { handleGet { BookController.getBookshelf(it) } }
                get("/getChapterList") {
                    handleGet { parameters ->
                        val result = BookController.getChapterList(parameters)
                        val client = parameters["progressClient"]?.singleOrNull()
                        val url = parameters["url"]?.singleOrNull()
                        if (result.isSuccess && client != null && url != null) {
                            call.response.header(HttpHeaders.CacheControl, "no-store")
                            call.response.header("X-Legado-Progress-Session", progressSessions.open(client, url))
                        }
                        result
                    }
                }
                get("/refreshToc") { handleGet { BookController.refreshToc(it) } }
                get("/getBookContent") { handleGet { BookController.getBookContent(it) } }
                get("/cover") { handleGet { BookController.getCover(it) } }
                get("/image") { handleGet { BookController.getImg(it) } }
                get("/getReadConfig") { handleGet { BookController.getWebReadConfig() } }
                get("/getRssSource") { handleGet { RssSourceController.getSource(it) } }
                get("/getRssSources") { handleGet { RssSourceController.sources } }
                get("/getReplaceRules") { handleGet { ReplaceRuleController.allRules } }

                get("{...}") {
                    WebService.serve()
                    var uri = call.request.path()
                    if (uri.endsWith("/")) uri += "index.html"
                    val inputStream = assetsWeb.getInputStream(uri)
                    if (inputStream != null) {
                        inputStream.use { stream ->
                            call.respondOutputStream(ContentType.parse(assetsWeb.getMimeType(uri))) {
                                stream.copyTo(this)
                            }
                        }
                    } else {
                        call.respond(HttpStatusCode.NotFound)
                    }
                }
            }
        }.start(wait = false)
    }

    fun startWebSocket(wsPort: Int) {
        wsServer = embeddedServer(CIO, port = wsPort) {
            requireWebAccess(access, socket = true)
            install(WebSockets)
            routing {
                webSocket("/bookSourceDebug") {
                    BookSourceDebugWebSocket(this).handle()
                }
                webSocket("/rssSourceDebug") {
                    RssSourceDebugWebSocket(this).handle()
                }
                webSocket("/searchBook") {
                    BookSearchWebSocket(this).handle()
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        server?.stop(0, 0)
        wsServer?.stop(0, 0)
    }

    private suspend fun RoutingContext.addLocalBook() {
        WebService.serve()
        val multipart = call.receiveMultipart()
        val returnData = withContext(Dispatchers.IO) {
            val tempFile = File.createTempFile("upload_", ".tmp", appCtx.cacheDir)
            var fileName: String? = null
            var hasFileData = false
            try {
                multipart.forEachPart { part ->
                    try {
                        when (part) {
                            is PartData.FormItem -> {
                                if (part.name == "fileName") fileName = part.value
                            }
                            is PartData.FileItem -> {
                                val channel = part.provider()
                                tempFile.outputStream().use { output ->
                                    val buffer = ByteArray(8192)
                                    while (true) {
                                        val bytesRead = channel.readAvailable(buffer)
                                        if (bytesRead == -1) break
                                        output.write(buffer, 0, bytesRead)
                                    }
                                }
                                hasFileData = true
                                if (fileName == null) fileName = part.originalFileName
                            }
                            else -> Unit
                        }
                    } finally {
                        part.dispose()
                    }
                }
                val name = fileName
                if (name == null || !hasFileData) return@withContext null

                try {
                    require(name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name) {
                        "无法保存此文件"
                    }
                    tempFile.inputStream().use {
                        val uri = LocalBook.saveBookFile(it, name, ::requireWebUploadAccess)
                        LocalBook.importFiles(uri, ::requireWebUploadAccess)
                    }
                    ReturnData().setData(true)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LogUtils.e(TAG, error.stackTraceStr)
                    ReturnData().setErrorMsg(error.localizedMessage ?: "Save book error")
                }
            } finally {
                tempFile.delete()
            }
        }
        if (returnData == null) {
            call.respond(HttpStatusCode.BadRequest, "Missing fileName or fileData")
        } else {
            respondReturnData(returnData)
        }
    }

    private fun requireWebUploadAccess(name: String, destination: Uri) {
        val bookUrl = if (destination.isContentScheme()) destination.toString() else requireNotNull(destination.path)
        require(!appDb.bookDao.hasPrivateFileName(name) && !appDb.bookDao.privateFacts(bookUrl).isPrivate) {
            "无法保存此文件"
        }
    }

    private suspend fun RoutingContext.handlePost(
        block: suspend (String?) -> ReturnData
    ) {
        WebService.serve()
        try {
            val postData = call.receiveText()
            val returnData = block(postData)
            respondReturnData(returnData)
        } catch (e: Exception) {
            LogUtils.e(TAG, e.stackTraceStr)
            respondReturnData(ReturnData().setErrorMsg(e.localizedMessage ?: e.message ?: "Unknown error"))
        }
    }

    private suspend fun RoutingContext.handleGet(
        block: suspend (Map<String, List<String>>) -> ReturnData?
    ) {
        WebService.serve()
        try {
            val parameters = call.queryParameters.entries()
                .associate { it.key to it.value }
            val returnData = block(parameters)
            if (returnData != null) {
                respondReturnData(returnData)
            } else {
                call.respond(HttpStatusCode.NotFound)
            }
        } catch (e: Exception) {
            LogUtils.e(TAG, e.stackTraceStr)
            respondReturnData(ReturnData().setErrorMsg(e.localizedMessage ?: e.message ?: "Unknown error"))
        }
    }

    private suspend fun RoutingContext.respondReturnData(returnData: ReturnData) {
        if (returnData.data is Bitmap) {
            val bitmap = returnData.data as Bitmap
            val outputStream = ByteArrayOutputStream()
            withContext(Dispatchers.IO) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            }
            call.respondBytes(outputStream.toByteArray(), ContentType.Image.PNG)
        } else {
            call.respond(returnData)
        }
    }

    companion object {
        private const val TAG = "KtorServer"
    }
}
