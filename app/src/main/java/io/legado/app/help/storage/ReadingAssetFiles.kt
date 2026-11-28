package io.legado.app.help.storage

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import io.legado.app.domain.model.ReadingAssetKind
import io.legado.app.help.crypto.digest
import io.legado.app.help.crypto.toHexString
import io.legado.app.help.isFontFileName
import io.legado.app.lib.cloud.copyBoundedTo
import io.legado.app.utils.externalFiles
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale

internal enum class ReadingAssetDirectory(val folder: String, val kind: ReadingAssetKind) {
    Backgrounds("bg", ReadingAssetKind.Image),
    ReaderFonts("font", ReadingAssetKind.Font),
    AppFonts("fonts", ReadingAssetKind.Font);

    fun localFolder(context: Context): File =
        File(if (this == AppFonts) context.filesDir else context.externalFiles, folder)

    fun list(root: File): List<File> = root.listFiles()
        .orEmpty()
        .filter { it.isFile && kind.acceptsAssetName(it.name) }
}

internal fun ReadingAssetKind.acceptsAssetName(name: String): Boolean {
    if (name.isBlank() || name.startsWith('.') || name.any { it == '/' || it == '\\' }) return false
    return when (this) {
        ReadingAssetKind.Image -> name.substringAfterLast('.', "").lowercase(Locale.ROOT) in imageExtensions
        ReadingAssetKind.Font -> isFontFileName(name)
    }
}

private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif")

internal const val MaxReadingAssetBytes = 128L * 1024 * 1024
internal val readingAssetFileLock = Mutex()

/** Stage on the destination filesystem. The library only exposes complete, validated files. */
internal suspend fun installReadingAsset(
    input: InputStream,
    destination: File,
    kind: ReadingAssetKind,
    displayName: String,
    validate: Boolean = true,
): File {
    val name = displayName.replace('\\', '/').substringAfterLast('/')
        .map { if (it.isISOControl()) '_' else it }
        .joinToString("")
    if (!kind.acceptsAssetName(name)) throw IOException("Unsupported asset type")
    if (!destination.isDirectory && !destination.mkdirs() && !destination.isDirectory) {
        throw IOException("Could not create asset directory")
    }
    val staged = File.createTempFile(".asset-", ".tmp", destination)
    try {
        staged.outputStream().buffered().use { input.copyBoundedTo(it, MaxReadingAssetBytes) }
        if (validate) {
            when (kind) {
                ReadingAssetKind.Image -> {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(staged.path, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Unreadable image")
                }
                ReadingAssetKind.Font -> {
                    if (Typeface.Builder(staged).build() == null) throw IOException("Unreadable font")
                }
            }
        }
        return readingAssetFileLock.withLock { publishReadingAsset(staged, destination, name) }
    } finally {
        staged.delete()
    }
}

private fun publishReadingAsset(staged: File, destination: File, name: String): File {
    val extension = name.substringAfterLast('.')
    val base = name.substringBeforeLast('.').take(72)
    val preferred = File(destination, "$base.$extension")
    if (!preferred.exists()) {
        if (!staged.renameTo(preferred)) throw IOException("Could not save asset")
        return preferred
    }
    val digest = staged.assetDigest()
    if (preferred.sameAsset(staged.length(), digest)) return preferred
    var suffix = 0
    while (true) {
        val collisionSuffix = if (suffix == 0) "" else "-$suffix"
        val target = File(destination, "$base-${digest.take(12)}$collisionSuffix.$extension")
        if (!target.exists()) {
            if (!staged.renameTo(target)) throw IOException("Could not save asset")
            return target
        }
        if (target.sameAsset(staged.length(), digest)) return target
        suffix++
    }
}

private fun File.sameAsset(size: Long, digest: String): Boolean =
    isFile && length() == size && assetDigest() == digest

private fun File.assetDigest(): String = inputStream().use { digest("SHA-256", it).toHexString() }
