package io.legado.app.ui.ai.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.settingItem.CompactSwitchSettingItem
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.collections.immutable.ImmutableList

@Composable
internal fun AiChatToolsSheet(
    show: Boolean,
    tools: ImmutableList<AiChatToolUi>,
    onDismiss: () -> Unit,
    onEnabledChange: (String, Boolean) -> Unit,
) {
    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.ai_tool_management),
        animateContentSize = false,
    ) {
        val sections = remember(tools) {
            tools.groupBy { tool ->
                toolTitles.entries.firstOrNull { tool.name in it.value }?.key
                    ?: R.string.ai_tool_group_other
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "scope") {
                AppText(
                    text = stringResource(R.string.ai_tool_management_scope),
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    style = LegadoTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            for (section in toolTitles.keys + R.string.ai_tool_group_other) {
                val entries = sections[section] ?: continue
                item(key = section, contentType = "heading") {
                    AppText(
                        text = stringResource(section),
                        style = LegadoTheme.typography.labelLarge,
                        color = LegadoTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(start = 12.dp, top = 12.dp, bottom = 4.dp)
                            .semantics { heading() },
                    )
                }
                items(entries, key = { it.name }, contentType = { "tool" }) { tool ->
                    val titleId = toolTitles[section]?.get(tool.name)
                    CompactSwitchSettingItem(
                        title = titleId?.let { stringResource(it) } ?: tool.name,
                        description = if (tool.requiresConfirmation) {
                            stringResource(R.string.ai_tool_summary_confirm, tool.name)
                        } else {
                            tool.name
                        },
                        checked = tool.enabled,
                        onCheckedChange = { onEnabledChange(tool.name, it) },
                    )
                }
            }
        }
    }
}

private val toolTitles = mapOf(
    R.string.ai_tool_group_books to mapOf(
        "search_books" to R.string.ai_tool_search_books,
        "list_book_groups" to R.string.book_group,
        "get_book_detail" to R.string.ai_tool_book_detail,
        "get_reading_progress" to R.string.ai_tool_reading_progress,
        "list_book_chapters" to R.string.ai_tool_chapters,
        "get_chapter_content" to R.string.ai_tool_chapter_content,
        "get_chapter_window" to R.string.ai_tool_chapter_window,
        "search_chapter_content" to R.string.ai_tool_search_content,
    ),
    R.string.ai_tool_group_notes to mapOf(
        "search_bookmarks" to R.string.ai_tool_search_bookmarks,
        "get_recent_notes" to R.string.ai_tool_recent_notes,
        "get_reading_stats" to R.string.ai_tool_reading_stats,
    ),
    R.string.ai_tool_group_story to mapOf(
        "search_book_characters" to R.string.ai_tool_search_characters,
        "get_character_profile" to R.string.ai_tool_character_profile,
        "search_book_knowledge" to R.string.ai_tool_search_knowledge,
        "get_book_outline" to R.string.ai_tool_book_outline,
        "save_book_character_profile" to R.string.ai_tool_save_character,
        "save_book_character_event" to R.string.ai_tool_save_event,
        "save_book_character_relation" to R.string.ai_tool_save_relation,
        "save_book_knowledge_entry" to R.string.ai_tool_save_knowledge,
        "save_book_outline_node" to R.string.ai_tool_save_outline,
    ),
    R.string.ai_tool_group_memory to mapOf(
        "get_ai_artifacts" to R.string.ai_tool_get_artifacts,
        "save_ai_artifact" to R.string.ai_tool_save_artifact,
        "recall_memory" to R.string.ai_tool_recall_memory,
        "save_memory" to R.string.ai_tool_save_memory,
        "delete_memory" to R.string.ai_tool_delete_memory,
    ),
)
