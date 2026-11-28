package io.legado.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
internal data class WebReadingMark(
    val id: String = "",
    val time: Long = 0,
    val bookName: String = "",
    val bookAuthor: String = "",
    val bookUrl: String = "",
    val chapterIndex: Int? = null,
    val chapterName: String = "",
    val chapterPos: Int = 0,
    val bookText: String = "",
    val content: String = "",
    val anchorJson: String = "",
    val styleJson: String = "",
    val note: String = "",
    val enabled: Boolean? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    val key get() = if (time != 0L) "bookmark:$time" else "mark:$id"
}

@Serializable
internal data class WebReadingMarkChange(
    val key: String,
    val bookId: String,
    val revision: String,
    val mark: WebReadingMark? = null,
)

@Serializable
internal data class WebReadingMarkRecord(
    val key: String,
    val bookId: String,
    val revision: String,
    val version: Int,
    val mark: WebReadingMark? = null,
)

@Serializable
internal data class WebMarkBaseline(
    val bookId: String,
    val revision: String = "",
    val version: Int = 0,
    val localHash: String? = null,
    val conflict: Boolean = false,
)

internal data class WebMarkReconciliation(val baseline: WebMarkBaseline, val apply: Boolean = false)

internal fun mergeWebMark(remote: WebReadingMark, local: WebReadingMark?): WebReadingMark {
    if (local == null) return remote
    // A note edit does not re-anchor an existing mark to a different edition of chapter text.
    return remote.copy(
        chapterIndex = local.chapterIndex,
        chapterName = local.chapterName,
        chapterPos = local.chapterPos,
        bookText = local.bookText,
        anchorJson = local.anchorJson,
    )
}

internal fun reconcileWebMark(
    previous: WebMarkBaseline?,
    localHash: String?,
    remote: WebReadingMarkRecord,
    remoteHash: String?,
): WebMarkReconciliation {
    val confirmed = WebMarkBaseline(remote.bookId, remote.revision, remote.version, localHash)
    if (localHash == remoteHash) return WebMarkReconciliation(confirmed)
    val conflict = confirmed.copy(conflict = true)
    if (previous == null) {
        return if (localHash != null) WebMarkReconciliation(conflict)
        else WebMarkReconciliation(confirmed.copy(localHash = remoteHash), apply = true)
    }
    if (previous.bookId != remote.bookId) return WebMarkReconciliation(conflict)
    if (previous.revision == remote.revision) return WebMarkReconciliation(previous)
    if (previous.conflict || previous.localHash != localHash || remote.version <= previous.version) {
        return WebMarkReconciliation(conflict)
    }
    return WebMarkReconciliation(confirmed.copy(localHash = remoteHash), apply = true)
}
