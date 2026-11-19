package io.legado.app.model.remote

import androidx.annotation.Keep
import io.legado.app.lib.webdav.WebDavFile
import io.legado.app.model.localBook.LocalBook

@Keep
data class RemoteBook(
    val filename: String,
    val path: String,
    val size: Long,
    val lastModify: Long,
    val contentType: String = "folder",
    val isOnBookShelf: Boolean = false,
    val localBookUrl: String? = null,
) {

    val isDir get() = contentType == "folder"

    constructor(webDavFile: WebDavFile) : this(
        webDavFile.displayName,
        webDavFile.path,
        webDavFile.size,
        webDavFile.lastModify,
        contentType = if (webDavFile.isDir) "folder" else webDavFile.displayName.substringAfterLast("."),
        isOnBookShelf = !webDavFile.isDir && LocalBook.isOnBookShelf(webDavFile.displayName),
    )

}
