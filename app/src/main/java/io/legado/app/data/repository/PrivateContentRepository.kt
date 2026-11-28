package io.legado.app.data.repository

import io.legado.app.data.dao.BookDao
import io.legado.app.domain.gateway.PrivateContentGateway
import io.legado.app.domain.model.PrivateBookFacts
import io.legado.app.domain.model.PrivateRecordSource
import io.legado.app.domain.model.readingPrivacyLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 私密书籍标记的数据实现。
 *
 * 只负责"单本标记"这一半；"所属分组私密"那一半由书架按 group 掩码在内存侧求并集，
 * 这样无需改动 BookDao 里十几处 BookShelfItem 投影。
 */
class PrivateContentRepository(
    private val bookDao: BookDao,
) : PrivateContentGateway {

    override fun flowPrivateBookUrls(): Flow<Set<String>> = bookDao.flowPrivateBookUrls()
        .map { it.toSet() }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    override suspend fun factsOf(bookUrl: String): PrivateBookFacts =
        withContext(Dispatchers.IO) { bookDao.privateFacts(bookUrl) }

    override fun flowPrivateGroupMasks(bookUrls: Set<String>): Flow<Map<String, Long>> {
        // Pre-Android 11 SQLite builds may only accept 999 bound parameters per statement.
        val batches = bookUrls.chunked(900).map(bookDao::flowPrivateGroupMasks)
        return when (batches.size) {
            0 -> flowOf(emptyMap())
            1 -> batches.single()
            else -> combine(batches) { results -> buildMap { results.forEach(::putAll) } }
        }
    }

    override fun flowPrivateRecordSources(names: Set<String>?): Flow<List<PrivateRecordSource>> {
        if (names?.isEmpty() == true) return flowOf(emptyList())
        val sources = bookDao.flowPrivateRecordSources()
        if (names == null) return sources
        // SQLite string equality cannot match titles normalized at recording time.
        val canonical = names.mapTo(hashSetOf(), ::readingPrivacyLabel)
        return sources.map { rows -> rows.filter { readingPrivacyLabel(it.name) in canonical } }
            .distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    override suspend fun setBooksPrivate(bookUrls: Set<String>, isPrivate: Boolean) {
        if (bookUrls.isEmpty()) return
        withContext(Dispatchers.IO) { bookDao.setBooksPrivate(bookUrls, isPrivate) }
    }
}
