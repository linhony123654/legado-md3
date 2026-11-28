package io.legado.app.domain.model

import kotlinx.serialization.Serializable
import java.security.MessageDigest

@Serializable
internal data class WebShelfBook(
    val bookUrl: String,
    val origin: String,
    val name: String,
    val author: String = "",
    val tocUrl: String = "",
    val coverUrl: String = "",
    val intro: String = "",
    val kind: String = "",
    val originName: String = "",
    val groups: List<String> = emptyList(),
) {
    val id get() = webShelfBookId(origin, bookUrl)
}

@Serializable
internal data class WebShelfGroup(val name: String, val order: Int)

@Serializable
internal data class WebShelfRecord(
    val id: String,
    val revision: Long = 0,
    val deleted: Boolean = false,
    val book: WebShelfBook? = null,
    val group: WebShelfGroup? = null,
) {
    fun value() = copy(revision = 0)
}

@Serializable
internal data class WebShelfSnapshot(
    val revision: Long = 0,
    val records: List<WebShelfRecord> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val bookOrder: WebShelfBookOrder? = null,
    val markSync: Boolean = false,
    val historySync: Boolean = false,
)

internal fun webShelfBookId(origin: String, bookUrl: String): String =
    webSha256("$origin\u0000$bookUrl")

internal fun webSha256(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()

internal fun webShelfChanges(
    previous: Map<String, WebShelfRecord>,
    local: Map<String, WebShelfRecord>,
    revisions: Map<String, Long>,
): List<WebShelfRecord> = (previous.keys + local.keys).mapNotNull { id ->
    if (local[id] == previous[id]) null
    else (local[id] ?: WebShelfRecord(id = id, deleted = true)).copy(revision = revisions[id] ?: 0)
}

/** Only defer an in-flight edit when the server kept the known value or accepted our submitted value. */
internal fun deferWebShelfRecord(
    captured: WebShelfRecord?,
    current: WebShelfRecord?,
    returned: WebShelfRecord,
    knownRevision: Long?,
): Boolean = current != captured && (
    returned.revision == knownRevision ||
        (returned.deleted && captured == null) ||
        (captured != null && returned.value() == captured)
    ) && !(returned.deleted && knownRevision != returned.revision)
