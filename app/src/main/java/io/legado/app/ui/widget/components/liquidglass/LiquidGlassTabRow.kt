package io.legado.app.ui.widget.components.liquidglass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LiquidGlassTier
import io.legado.app.ui.theme.LocalTopBarBackdrop
import io.legado.app.ui.theme.currentLiquidGlassConfig
import io.legado.app.ui.theme.fadingEdge
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private data class TabSlotBounds(val leftPx: Float, val widthPx: Float)

/**
 * Apple iOS 26 horizontal Liquid Glass category capsule bar (used for Bookshelf groups
 * and Explore category tabs).
 *
 * Uses a single lightweight [LiquidGlassTier.Subtle] outer glass capsule track (avoiding N
 * offscreen GPU passes) paired with a smoothly sliding Liquid Pill active indicator driven by
 * low-damping jelly spring physics (with gentle overshoot and velocity-based horizontal stretch).
 */
@Composable
internal fun LiquidGlassTabRow(
    titles: List<String>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
) {
    if (titles.isEmpty()) return
    val clampedIndex = selectedIndex.coerceIn(titles.indices)
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val config = currentLiquidGlassConfig
    val backdrop = LocalTopBarBackdrop.current
    val isDark = LegadoTheme.isDark
    val primary = LegadoTheme.colorScheme.primary

    val tabSlots = remember(titles) { mutableStateMapOf<Int, TabSlotBounds>() }
    val pillLeftAnim = remember { Animatable(0f) }
    val pillWidthAnim = remember { Animatable(0f) }
    var initialized by remember(titles) { mutableIntStateOf(0) }
    var lastSelectedIndex by remember(scrollState) { mutableIntStateOf(-1) }

    val selectedBounds = tabSlots[clampedIndex]
    LaunchedEffect(clampedIndex, selectedBounds) {
        val bounds = selectedBounds ?: return@LaunchedEffect
        if (initialized == 0) {
            pillLeftAnim.snapTo(bounds.leftPx)
            pillWidthAnim.snapTo(bounds.widthPx)
            initialized = 1
        } else {
            val springSpec = spring<Float>(
                dampingRatio = 0.68f,
                stiffness = 380f,
                visibilityThreshold = 0.5f,
            )
            launch { pillLeftAnim.animateTo(bounds.leftPx, springSpec) }
            launch { pillWidthAnim.animateTo(bounds.widthPx, springSpec) }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val viewportPx = with(density) { maxWidth.roundToPx() }

        LaunchedEffect(clampedIndex, selectedBounds, scrollState.maxValue, scrollState.viewportSize, scrollable) {
            if (!scrollable || scrollState.maxValue <= 0) {
                lastSelectedIndex = clampedIndex
                return@LaunchedEffect
            }
            val bounds = selectedBounds ?: return@LaunchedEffect
            val viewWidth = scrollState.viewportSize.takeIf { it > 0 } ?: viewportPx
            val centerPx = bounds.leftPx + bounds.widthPx * 0.5f
            val target = (centerPx - viewWidth * 0.5f).roundToInt().coerceIn(0, scrollState.maxValue)
            if (lastSelectedIndex < 0 || lastSelectedIndex == clampedIndex) {
                scrollState.scrollTo(target)
            } else {
                scrollState.animateScrollTo(target)
            }
            lastSelectedIndex = clampedIndex
        }

        val trackHorizontalModifier = if (scrollable) {
            Modifier
                .fillMaxWidth()
                .fadingEdge(scrollState, gradientWidth = 14.dp)
                .horizontalScroll(scrollState)
                .padding(horizontal = 4.dp, vertical = 5.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 5.dp)
        }

        val trackTint = config?.controlSurfaceTint ?: if (isDark) {
            Color(0xFF171D2B).copy(alpha = 0.72f)
        } else {
            Color.White.copy(alpha = 0.78f)
        }

        val activePillTint = if (isDark) {
            primary.copy(alpha = 0.30f)
        } else {
            primary.copy(alpha = 0.16f)
        }

        Box(modifier = trackHorizontalModifier) {
            Box(
                modifier = Modifier
                    .then(if (scrollable) Modifier else Modifier.fillMaxWidth())
                    .height(40.dp)
                    .liquidGlassBackdrop(
                        backdrop = backdrop,
                        shape = LiquidGlassShapes.Capsule,
                        tier = LiquidGlassTier.Subtle,
                        tintColor = trackTint,
                        depthEffect = false,
                        emphasizedRim = false,
                        shadowRadius = 8.dp,
                    )
                    .padding(3.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                // Smoothly sliding spring Liquid Pill indicator beneath tab labels.
                if (pillWidthAnim.value > 0f) {
                    val pillWidthDp = with(density) { pillWidthAnim.value.toDp() }
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(pillLeftAnim.value.roundToInt(), 0) }
                            .width(pillWidthDp)
                            .height(34.dp)
                            .graphicsLayer {
                                val velocityPx = abs(pillLeftAnim.velocity)
                                val stretch = (velocityPx / 6000f).coerceIn(0f, 0.12f)
                                scaleX = 1f + stretch
                                scaleY = 1f - stretch * 0.35f
                            }
                            .shadow(
                                elevation = 4.dp,
                                shape = LiquidGlassShapes.Capsule,
                                clip = false,
                                ambientColor = config?.shadowColor ?: Color.Black.copy(alpha = 0.12f),
                                spotColor = config?.shadowColor ?: Color.Black.copy(alpha = 0.12f),
                            )
                            .clip(LiquidGlassShapes.Capsule)
                            .background(activePillTint, LiquidGlassShapes.Capsule)
                            .then(
                                if (config != null) {
                                    Modifier
                                        .background(config.floatingSheenBrush(), LiquidGlassShapes.Capsule)
                                        .border(
                                            BorderStroke(0.65.dp, config.floatingRimBrush(emphasized = true)),
                                            LiquidGlassShapes.Capsule,
                                        )
                                } else {
                                    Modifier
                                }
                            )
                    )
                }

                Row(
                    modifier = if (scrollable) Modifier else Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    titles.forEachIndexed { index, title ->
                        val isSelected = index == clampedIndex
                        val interactionSource = remember { MutableInteractionSource() }
                        val textColor by animateColorAsState(
                            targetValue = when {
                                isSelected && isDark -> Color.White
                                isSelected -> primary
                                else -> LegadoTheme.colorScheme.onSurface.copy(alpha = 0.80f)
                            },
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
                            label = "liquidTabText",
                        )
                        val slotModifier = (if (scrollable) {
                            Modifier.defaultMinSize(minWidth = 52.dp)
                        } else {
                            Modifier.weight(1f)
                        })
                            .height(34.dp)
                            .onGloballyPositioned { coords ->
                                val next = TabSlotBounds(
                                    leftPx = coords.positionInParent().x,
                                    widthPx = coords.size.width.toFloat(),
                                )
                                if (tabSlots[index] != next) {
                                    tabSlots[index] = next
                                }
                            }
                            .liquidGlassSpringPress(interactionSource, pressedScale = 0.94f)
                            .clip(LiquidGlassShapes.Capsule)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Tab,
                                onClick = { onTabSelected(index) },
                            )
                            .semantics { this.selected = isSelected }
                            .padding(horizontal = 14.dp)

                        Box(
                            modifier = slotModifier,
                            contentAlignment = Alignment.Center,
                        ) {
                            AppText(
                                text = title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = LegadoTheme.typography.labelLargeEmphasized.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = textColor,
                            )
                        }
                    }
                }
            }
        }
    }
}
