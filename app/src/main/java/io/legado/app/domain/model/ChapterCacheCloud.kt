package io.legado.app.domain.model

import kotlinx.serialization.Serializable

/** Legado Archive cache_index.json entry. The optional manifest file speeds up chapter lists. */
@Serializable
data class CloudCachedBook(
    val cacheKey: String = "",
    val groupKey: String = "",
    val sourceKey: String = "",
    val mode: String = "BOOK",
    val bookUrl: String = "",
    val origin: String = "",
    val originName: String = "",
    val name: String = "",
    val author: String = "",
    val coverUrl: String? = null,
    val intro: String? = null,
    val latestChapterTitle: String? = null,
    val type: Int = 0,
    val totalChapterCount: Int = 0,
    val cachedChapterCount: Int = 0,
    val zipFileName: String = "",
    val updatedAt: Long = 0,
    val manifestFileName: String? = null,
) {
    fun matchesSource(bookUrl: String, origin: String): Boolean =
        mode == "BOOK" && this.bookUrl == bookUrl && (this.origin.isEmpty() || this.origin == origin)
}

data class CloudCachedChapter(
    val url: String,
    val title: String,
    val index: Int,
    val cached: Boolean,
)
