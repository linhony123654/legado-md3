package io.legado.app.ui.widget.components.button

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LegadoTheme.composeEngine
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.liquidglass.LiquidGlassShapes
import io.legado.app.ui.widget.components.liquidglass.liquidGlassCard
import io.legado.app.ui.widget.components.liquidglass.liquidGlassSpringPress
import io.legado.app.ui.widget.components.text.AppText
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text as MiuixText

@Composable
fun ToggleChip(
    label: String,
    selected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checkedContentDescription: String = "已选择",
    uncheckedContentDescription: String = "未选择"
) {
    when (composeEngine) {
        ComposeEngine.Miuix -> {
            val contentColor = MiuixTheme.colorScheme.onSurface
                .copy(alpha = if (enabled) 1f else DISABLED_ALPHA)
            NormalCard (
                modifier = modifier
                    .padding(vertical = 2.dp)
                    .semantics {
                        toggleableState = if (selected) {
                            ToggleableState.On
                        } else {
                            ToggleableState.Off
                        }
                        stateDescription = if (selected) {
                            checkedContentDescription
                        } else {
                            uncheckedContentDescription
                        }
                        if (!enabled) disabled()
                    },
                cornerRadius = 12.dp,
                // 不给 onClick 就是不可点：BaseCard 不再挂 combinedClickable，禁用态也不会有水波纹
                onClick = if (enabled) onToggle else null,
                containerColor = if (selected) {
                    MiuixTheme.colorScheme.secondaryContainer
                } else {
                    MiuixTheme.colorScheme.surfaceContainer
                }
            ) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    AnimatedVisibility(
                        visible = selected
                    ) {
                        MiuixIcon(
                            imageVector = Icons.Default.Check,
                            contentDescription = checkedContentDescription,
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(16.dp),
                            tint = (if (selected) MiuixTheme.colorScheme.primary
                            else MiuixTheme.colorScheme.onSurface)
                                .copy(alpha = if (enabled) 1f else DISABLED_ALPHA)
                        )
                    }

                    MiuixText(
                        modifier = Modifier
                            .padding(vertical = 8.dp),
                        text = label,
                        style = LegadoTheme.typography.labelMediumEmphasized,
                        maxLines = 1,
                        softWrap = false,
                        color = contentColor
                    )
                }
            }
        }
        ComposeEngine.LiquidGlass -> {
            val interactionSource = remember { MutableInteractionSource() }
            val primary = LegadoTheme.colorScheme.primary
            val isDark = LegadoTheme.isDark
            val tint = if (selected) {
                primary.copy(alpha = if (isDark) 0.30f else 0.18f)
            } else {
                null
            }
            val contentColor = when {
                selected && isDark -> Color.White
                selected -> primary
                else -> LegadoTheme.colorScheme.onSurface
            }.copy(alpha = if (enabled) 1f else DISABLED_ALPHA)
            Row(
                modifier = modifier
                    .padding(vertical = 2.dp)
                    .liquidGlassSpringPress(interactionSource, pressedScale = 0.94f, enabled = enabled)
                    .liquidGlassCard(
                        shape = LiquidGlassShapes.Capsule,
                        tintColor = tint,
                        elevation = if (selected) 6.dp else 3.dp,
                        emphasizedRim = selected,
                    )
                    .then(
                        if (enabled) {
                            Modifier.clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                onClick = onToggle,
                            )
                        } else {
                            Modifier
                        }
                    )
                    .semantics {
                        toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
                        stateDescription = if (selected) checkedContentDescription else uncheckedContentDescription
                        if (!enabled) disabled()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                AnimatedVisibility(visible = selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = checkedContentDescription,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(16.dp),
                        tint = contentColor,
                    )
                }
                AppText(
                    text = label,
                    style = LegadoTheme.typography.labelMediumEmphasized,
                    maxLines = 1,
                    softWrap = false,
                    color = contentColor,
                )
            }
        }
        ComposeEngine.Material, ComposeEngine.Mochi, ComposeEngine.Coui -> {
            FilterChip(
                selected = selected,
                onClick = onToggle,
                modifier = modifier,
                enabled = enabled,
                label = { Text(label) },
                leadingIcon = if (selected) {
                    {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = checkedContentDescription,
                            Modifier.size(FilterChipDefaults.IconSize)
                        )
                    }
                } else null
            )
        }
    }
}

/** 禁用态内容透明度：与系列按钮（SeriesButton）的 disabledContentColor 同一口径。 */
private const val DISABLED_ALPHA = 0.38f
