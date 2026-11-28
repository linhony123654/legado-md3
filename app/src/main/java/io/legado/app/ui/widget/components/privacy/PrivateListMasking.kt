package io.legado.app.ui.widget.components.privacy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.domain.gateway.PrivateAccessGateway
import io.legado.app.domain.gateway.PrivateContentGateway
import io.legado.app.domain.model.LockedReadingRecords
import io.legado.app.domain.model.PrivateAccessState
import org.koin.compose.koinInject

/**
 * 列表页共用：这批书里**此刻需要脱敏**的是哪些。
 *
 * 只服务"列表里的条目"：命中集合里的 bookUrl 应换成模糊封面 + 不显示任何文本
 * （见 [PrivateLockedCover] 与书架卡片的做法）。判定与书架、详情页、阅读器闸门共用同一套
 * 规则（私密 ∪ 分组 + 授权 + 打开书籍时验证），不另立第二份。
 *
 * 放在 composable 里而不是各页 ViewModel：列表页只需要一个"要不要脱敏"的布尔，
 * 让四处列表各写一遍 VM 管线反而更容易漂移。网关访问收在这一个组件内，调用方不碰数据层。
 */
@Composable
fun rememberPrivateLockedBookUrls(bookUrls: List<String>): Set<String> {
    val urls = remember(bookUrls) { bookUrls.toSet() }
    if (urls.isEmpty()) return emptySet()
    return rememberPrivateVisibility(urls, emptySet()) { access ->
        val content: PrivateContentGateway = koinInject()
        val groups by remember(content, urls) { content.flowPrivateGroupMasks(urls) }
            .collectAsStateWithLifecycle(initialValue = null)
        groups?.filterNot { (url, group) -> access.isTargetGranted(url, group) }?.keys ?: urls
    }
}

/** Keep old authorizations out of the first composition after a target change or foreground return. */
@Composable
private fun <T> rememberPrivateVisibility(
    pending: T,
    granted: T,
    resolve: @Composable (PrivateAccessState) -> T,
): T {
    val gateway: PrivateAccessGateway = koinInject()
    var generation by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(gateway) { onStopOrDispose { generation++ } }
    return key(gateway, generation) {
        val access by gateway.state.collectAsStateWithLifecycle(initialValue = null)
        val settings by gateway.settings.collectAsStateWithLifecycle(initialValue = null)
        val current = access
        val config = settings
        when {
            current == null || config == null -> pending
            !config.verifyOnOpenBook || current.isUnlocked -> granted
            !config.enabled && !current.isEnabled -> granted
            !config.enabled || !current.isEnabled -> pending
            else -> key(pending) { resolve(current) }
        }
    }
}

/**
 * 只有书名 + 作者的列表条目（阅读记录）的标识。
 *
 * 这类表里没存 bookUrl，所以只能拿书名+作者当身份。
 */
data class PrivateRecordKey(val name: String, val author: String)

/**
 * 与 [rememberPrivateLockedBookUrls] 同义，只是换成"按名+作者"的入口。
 *
 * 阅读记录、书签这类表里没有 bookUrl，只能反查 books；反查不到按"与私密无关"处理。
 */
@Composable
fun rememberPrivateLockedRecords(records: List<PrivateRecordKey>): Set<PrivateRecordKey> =
    rememberPrivateRecordVisibility(records, hasUnlistedContributors = false).locked

internal data class PrivateRecordVisibility(val locked: Set<PrivateRecordKey>, val showTotals: Boolean)

@Composable
internal fun rememberPrivateRecordVisibility(
    records: List<PrivateRecordKey>,
    hasUnlistedContributors: Boolean,
): PrivateRecordVisibility {
    val keys = remember(records) { records.toSet() }
    val granted = PrivateRecordVisibility(emptySet(), showTotals = true)
    if (keys.isEmpty() && !hasUnlistedContributors) return granted
    val pending = PrivateRecordVisibility(keys, showTotals = false)
    return rememberPrivateVisibility(pending, granted) { access ->
        key(hasUnlistedContributors) {
            val content: PrivateContentGateway = koinInject()
            val names = remember(keys, hasUnlistedContributors) {
                if (hasUnlistedContributors) null else keys.mapTo(mutableSetOf()) { it.name }
            }
            val sources by remember(content, names) { content.flowPrivateRecordSources(names) }
                .collectAsStateWithLifecycle(initialValue = null)
            val current = sources
            if (current == null) pending else remember(keys, current, access) {
                val inaccessible = LockedReadingRecords(current, access::isTargetGranted)
                val locked = keys.filterTo(mutableSetOf()) { inaccessible.contains(it.name, it.author) }
                PrivateRecordVisibility(locked, locked.isEmpty() && (!hasUnlistedContributors || inaccessible.isEmpty))
            }
        }
    }
}
