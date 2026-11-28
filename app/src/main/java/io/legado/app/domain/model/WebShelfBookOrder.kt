package io.legado.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
internal data class WebShelfBookOrder(
    val revision: String,
    val arranged: Boolean,
    val books: List<String>,
)

@Serializable
internal data class WebShelfOrderState(val remote: WebShelfBookOrder, val local: List<String>)

internal data class WebShelfOrderEdit(val books: List<String> = emptyList(), val conflict: Boolean = false)

internal fun relativeWebShelfOrderChanged(before: List<String>, after: List<String>): Boolean {
    val common = before.toHashSet().apply { retainAll(after.toHashSet()) }
    return before.filter(common::contains) != after.filter(common::contains)
}

internal fun webShelfOrderEdit(
    previous: WebShelfOrderState?,
    captured: List<String>,
    remote: WebShelfBookOrder,
): WebShelfOrderEdit {
    val shared = remote.books.toHashSet()
    if (previous == null) {
        val seed = captured.filter(shared::contains)
        return WebShelfOrderEdit(seed.takeIf { !remote.arranged && it.size >= 2 }.orEmpty())
    }
    val known = previous.local.toHashSet()
    val current = captured.filter { it in known && it in shared }
    val currentIds = current.toHashSet()
    val baseline = previous.local.filter(currentIds::contains)
    val first = current.indices.firstOrNull { current[it] != baseline[it] } ?: return WebShelfOrderEdit()
    val last = current.indices.last { current[it] != baseline[it] }
    val edit = current.subList(first, last + 1)
    if (!remote.arranged) return WebShelfOrderEdit(edit)
    if (!relativeWebShelfOrderChanged(edit, remote.books)) return WebShelfOrderEdit()
    val affected = edit.toHashSet()
    val remoteBefore = previous.remote.books.filter(affected::contains)
    if (previous.remote.arranged && relativeWebShelfOrderChanged(remoteBefore, remote.books)) {
        return WebShelfOrderEdit(conflict = true)
    }
    return WebShelfOrderEdit(edit)
}

/** Replace the slots occupied by selected books while leaving every other book in place. */
internal fun <T> applyWebShelfOrder(
    shelf: List<Pair<String?, T>>,
    order: List<String>,
): List<Pair<String?, T>> {
    val selected = order.toHashSet()
    val present = shelf.filter { it.first in selected }.associateBy { it.first }
    val reordered = order.mapNotNull(present::get).iterator()
    return shelf.map { if (it.first in present) reordered.next() else it }
}
