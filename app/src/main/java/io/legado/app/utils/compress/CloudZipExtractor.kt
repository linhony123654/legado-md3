package io.legado.app.utils.compress

import io.legado.app.lib.cloud.copyBoundedTo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Extracts a cloud archive into a private staging directory before it can affect local data. */
internal object CloudZipExtractor {
    const val MAX_ARCHIVE_BYTES = 2L * 1024 * 1024 * 1024
    private const val MAX_ENTRY_BYTES = 256L * 1024 * 1024
    private const val MAX_ENTRIES = 150_000

    suspend fun extract(zipFile: File, destination: File) {
        val root = destination.canonicalFile
        check(root.mkdirs() || root.isDirectory)
        val paths = hashSetOf<String>()
        val context = currentCoroutineContext()
        var totalBytes = 0L
        ZipFile(zipFile).use { zip ->
            if (zip.size() > MAX_ENTRIES) throw IOException("Cloud archive contains too many entries")
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                context.ensureActive()
                val entry = entries.nextElement()
                val name = entry.name
                val relative = name.removeSuffix("/")
                if ('\\' in name || '\u0000' in name || ':' in relative ||
                    relative.split('/').any { it.isEmpty() || it == "." || it == ".." } ||
                    !paths.add(relative)
                ) {
                    throw IOException("Cloud archive contains an invalid or repeated path")
                }
                val file = File(root, relative).canonicalFile
                if (!file.toPath().startsWith(root.toPath())) throw IOException("Cloud archive escapes its staging directory")
                if (entry.isDirectory) {
                    check(file.mkdirs() || file.isDirectory)
                    continue
                }
                val limit = minOf(MAX_ENTRY_BYTES, MAX_ARCHIVE_BYTES - totalBytes)
                if (entry.size > limit) throw IOException("Cloud archive exceeds the allowed size")
                check(file.parentFile?.let { it.mkdirs() || it.isDirectory } == true)
                totalBytes += zip.getInputStream(entry).use { input ->
                    file.outputStream().buffered().use { output -> input.copyBoundedTo(output, limit) }
                }
            }
        }
    }
}
