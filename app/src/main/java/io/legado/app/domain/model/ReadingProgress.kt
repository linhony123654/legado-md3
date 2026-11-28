package io.legado.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class ReadingProgress(
    val name: String,
    val author: String,
    val durChapterIndex: Int,
    val durChapterPos: Int,
    val durChapterTime: Long,
    val durChapterTitle: String? = null,
)

@Serializable
data class ReadingProgressCheckpoint(
    val progress: ReadingProgress,
    val syncedAt: Long,
    val deviceName: String? = null,
    val generation: String? = null,
)

internal fun ReadingProgress.samePositionAs(other: ReadingProgress): Boolean =
    durChapterIndex == other.durChapterIndex && durChapterPos == other.durChapterPos

internal fun ReadingProgress.comparePosition(other: ReadingProgress): Int {
    val chapterOrder = durChapterIndex.compareTo(other.durChapterIndex)
    return if (chapterOrder == 0) durChapterPos.compareTo(other.durChapterPos) else chapterOrder
}

data class ReadingProgressSyncState(
    val cloud: ReadingProgressCheckpoint? = null,
    val pending: ReadingProgress? = null,
    val recoverable: ReadingProgress? = null,
    val issue: Issue? = null,
) {
    enum class Issue { NETWORK, VERSION_CHECK, DIFFERENT_CATALOGUE }
}

/** Carries the remote head and whether this device has adopted its explicit overwrite. */
data class ReadingProgressResume internal constructor(
    val checkpoint: ReadingProgressCheckpoint,
    val explicitlyReplaced: Boolean,
    internal val destination: String,
)

class ReadingProgressSample internal constructor(
    internal val destination: String,
    internal val bookUrl: String,
    internal val progress: ReadingProgress,
    internal val capturedAt: Long,
)
