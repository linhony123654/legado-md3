package io.legado.app.ui.widget.components.button

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.liquidglass.LiquidGlassShapes
import io.legado.app.ui.widget.components.liquidglass.liquidGlassCard
import io.legado.app.ui.widget.components.liquidglass.liquidGlassSpringPress
import io.legado.app.ui.widget.components.text.AppText
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (LegadoTheme.composeEngine) {
        ComposeEngine.Miuix -> {
            NormalCard(
                modifier = modifier
                    .minimumInteractiveComponentSize()
                    .semantics { role = Role.Button },
                cornerRadius = 12.dp,
                onClick = onClick,
                containerColor = MiuixTheme.colorScheme.surfaceContainer,
            ) {
                MiuixText(
                    text = label,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = LegadoTheme.typography.labelMediumEmphasized,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ComposeEngine.LiquidGlass -> {
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                modifier = modifier
                    .minimumInteractiveComponentSize()
                    .liquidGlassSpringPress(interactionSource, pressedScale = 0.94f)
                    .liquidGlassCard(
                        shape = LiquidGlassShapes.Capsule,
                        elevation = 4.dp,
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                AppText(
                    text = label,
                    style = LegadoTheme.typography.labelMediumEmphasized,
                    color = LegadoTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ComposeEngine.Material, ComposeEngine.Mochi, ComposeEngine.Coui -> {
            AssistChip(
                onClick = onClick,
                modifier = modifier,
                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}
