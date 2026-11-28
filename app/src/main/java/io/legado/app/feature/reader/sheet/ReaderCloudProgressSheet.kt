package io.legado.app.feature.reader.sheet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.ReadingProgressCheckpoint
import io.legado.app.domain.model.ReadingProgressSyncState
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

@Stable
data class ReaderCloudProgressState(
    val entries: ImmutableList<ReadingProgressCheckpoint> = persistentListOf(),
    val loading: Boolean = false,
    val errorMessage: Int? = null,
    val sync: ReadingProgressSyncState = ReadingProgressSyncState(),
)

@Composable
fun ReaderCloudProgressSheet(
    show: Boolean,
    state: ReaderCloudProgressState,
    chapterCount: Int,
    chapterIndex: Int,
    chapterPosition: Int,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
    onRestore: (ReadingProgressCheckpoint) -> Unit,
    onRestoreLocal: () -> Unit,
) {
    var confirmClear by remember(show) { mutableStateOf(false) }
    val title = stringResource(R.string.cloud_progress_title)
    AppModalBottomSheet(show = show, title = title, onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            val statusMessage = when (state.sync.issue) {
                ReadingProgressSyncState.Issue.NETWORK -> R.string.cloud_progress_upload_error
                ReadingProgressSyncState.Issue.VERSION_CHECK -> R.string.cloud_progress_version_error
                ReadingProgressSyncState.Issue.DIFFERENT_CATALOGUE -> R.string.cloud_progress_different_catalogue
                null -> if (state.sync.pending != null) R.string.cloud_progress_pending else null
            }
            if (statusMessage != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    AppText(stringResource(statusMessage), modifier = Modifier.weight(1f))
                    if (state.sync.pending != null && state.errorMessage == null) {
                        TextButton(enabled = !state.loading, onClick = onRefresh) {
                            AppText(stringResource(R.string.retry))
                        }
                    }
                }
            }
            val cloud = state.sync.cloud?.progress
            if (state.sync.issue != ReadingProgressSyncState.Issue.DIFFERENT_CATALOGUE && cloud != null &&
                (cloud.durChapterIndex > chapterIndex ||
                    (cloud.durChapterIndex == chapterIndex && cloud.durChapterPos > chapterPosition))
            ) {
                AppText(
                    stringResource(R.string.cloud_progress_further),
                    color = LegadoTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            state.sync.recoverable?.let { progress ->
                TextButton(enabled = !state.loading, onClick = onRestoreLocal) {
                    val chapter = progress.durChapterTitle?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.cloud_progress_chapter, progress.durChapterIndex + 1)
                    AppText(stringResource(R.string.cloud_progress_restore_local, chapter))
                }
            }
            if (state.errorMessage != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    AppText(stringResource(state.errorMessage), modifier = Modifier.weight(1f))
                    TextButton(enabled = !state.loading, onClick = onRefresh) {
                        AppText(stringResource(R.string.retry))
                    }
                }
            }
            if (state.loading) {
                Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                    AppCircularProgressIndicator()
                }
            } else if (state.entries.isEmpty() && state.errorMessage == null) {
                AppText(stringResource(R.string.cloud_progress_empty), modifier = Modifier.padding(vertical = 16.dp))
            }
            if (state.entries.isNotEmpty()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                    itemsIndexed(
                        state.entries,
                        key = { _, entry ->
                            val progress = entry.progress
                            "${progress.durChapterIndex}/${progress.durChapterPos}/${progress.durChapterTime}"
                        },
                    ) { index, entry ->
                        CloudProgressRow(entry, index == 0, chapterCount, !state.loading) { onRestore(entry) }
                        if (index < state.entries.lastIndex) {
                            HorizontalDivider(color = LegadoTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (state.errorMessage == null && state.sync.pending == null) {
                    TextButton(enabled = !state.loading, onClick = onRefresh) {
                        AppText(stringResource(R.string.menu_refresh))
                    }
                }
                if (state.entries.size > 1) {
                    TextButton(enabled = !state.loading, onClick = { confirmClear = true }) {
                        AppText(stringResource(R.string.cloud_progress_clear))
                    }
                }
            }
        }
    }
    AppAlertDialog(
        show = show && confirmClear,
        onDismissRequest = { confirmClear = false },
        title = stringResource(R.string.cloud_progress_clear),
        text = stringResource(R.string.cloud_progress_clear_confirm),
        confirmText = stringResource(R.string.clear),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            confirmClear = false
            onClear()
        },
        onDismiss = { confirmClear = false },
    )
}

@Composable
private fun CloudProgressRow(
    entry: ReadingProgressCheckpoint,
    latest: Boolean,
    chapterCount: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(entry.syncedAt, locale) {
        entry.syncedAt.takeIf { it > 0 }?.let {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM, locale).format(Date(it))
        }
    }
    val index = entry.progress.durChapterIndex
    val percent = remember(index, chapterCount, locale) {
        if (index !in 0 until chapterCount) null else NumberFormat.getPercentInstance(locale).apply {
            maximumFractionDigits = 1
        }.format(index.toDouble() / chapterCount)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AppText(
                text = entry.progress.durChapterTitle?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.cloud_progress_chapter, index + 1),
                style = LegadoTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val details = listOfNotNull(date, entry.deviceName?.takeIf { it.isNotBlank() }).joinToString(" · ")
            if (details.isNotEmpty()) {
                AppText(
                    text = details,
                    style = LegadoTheme.typography.bodySmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (latest) {
            AppText(
                text = stringResource(R.string.cloud_progress_latest),
                style = LegadoTheme.typography.labelMedium,
                color = LegadoTheme.colorScheme.primary,
            )
        }
        percent?.let {
            AppText(
                text = stringResource(R.string.cloud_progress_estimate, it),
                style = LegadoTheme.typography.labelMedium,
                color = LegadoTheme.colorScheme.onSurfaceVariant,
            )
        }
        AppIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}
