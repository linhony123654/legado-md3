package io.legado.app.ui.widget.components.liquidglass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.currentLiquidGlassConfig
import kotlin.math.roundToInt

/**
 * Apple iOS 26-inspired Liquid Glass Switch.
 *
 * Features spring-animated thumb travel, jelly horizontal elongation while pressed,
 * glossy rim highlight, and complete accessibility toggle semantics.
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    includeStateSemantics: Boolean = true,
) {
    val config = currentLiquidGlassConfig
    val isDark = LegadoTheme.isDark
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val trackWidth = 52.dp
    val trackHeight = 30.dp
    val trackPadding = 2.5.dp
    val baseThumbSize = 25.dp
    val pressedThumbWidth = 32.dp

    val thumbWidth by animateDpAsState(
        targetValue = if (enabled && isPressed) pressedThumbWidth else baseThumbSize,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 460f),
        label = "liquidSwitchThumbWidth",
    )
    val thumbScaleY by animateFloatAsState(
        targetValue = if (enabled && isPressed) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 460f),
        label = "liquidSwitchThumbScaleY",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackWidth - trackPadding * 2 - thumbWidth else 0.dp,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 400f),
        label = "liquidSwitchThumbOffset",
    )
    val activeTrackColor = config?.switchCheckedTrackColor ?: LegadoTheme.colorScheme.primary
    val inactiveTrackColor = if (isDark) {
        Color.White.copy(alpha = 0.18f)
    } else {
        Color(0xFF787880).copy(alpha = 0.22f)
    }
    val trackColor by animateColorAsState(
        targetValue = if (checked) activeTrackColor else inactiveTrackColor,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
        label = "liquidSwitchTrackColor",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (enabled && isPressed) {
            Color.White.copy(alpha = if (isDark) 0.54f else 0.66f)
        } else {
            Color.White
        },
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 420f),
        label = "liquidSwitchThumbColor",
    )
    val trackRimBrush = config?.floatingRimBrush(emphasized = isPressed)
        ?: Brush.linearGradient(
            0f to Color.White.copy(alpha = if (isDark) 0.30f else 0.65f),
            0.5f to Color.White.copy(alpha = 0.06f),
            1f to Color.White.copy(alpha = if (isDark) 0.22f else 0.45f),
        )

    val semanticsModifier = if (includeStateSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
            if (enabled) {
                onClick {
                    onCheckedChange(!checked)
                    true
                }
            } else {
                disabled()
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .then(semanticsModifier)
            .alpha(if (enabled) 1f else 0.45f)
            .size(trackWidth, trackHeight)
            .clip(LiquidGlassShapes.Capsule)
            .background(trackColor, LiquidGlassShapes.Capsule)
            .border(BorderStroke(0.65.dp, trackRimBrush), LiquidGlassShapes.Capsule)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = { onCheckedChange(!checked) },
            )
            .padding(trackPadding),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .graphicsLayer { scaleY = thumbScaleY }
                .size(width = thumbWidth, height = baseThumbSize)
                .shadow(
                    elevation = if (isPressed) 8.dp else 3.dp,
                    shape = LiquidGlassShapes.Capsule,
                    ambientColor = Color.Black.copy(alpha = 0.26f),
                    spotColor = Color.Black.copy(alpha = 0.26f),
                )
                .clip(LiquidGlassShapes.Capsule)
                .background(thumbColor, LiquidGlassShapes.Capsule)
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (isPressed) 0.72f else 0.24f),
                        0.45f to Color.White.copy(alpha = if (isPressed) 0.14f else 0.04f),
                        1f to Color.Transparent,
                    ),
                    LiquidGlassShapes.Capsule,
                )
                .border(
                    BorderStroke(
                        width = if (isPressed) 1.dp else 0.70.dp,
                        brush = Brush.linearGradient(
                            0.00f to Color.White,
                            0.45f to Color.White.copy(alpha = if (isPressed) 0.18f else 0.12f),
                            1.00f to Color.White.copy(alpha = if (isPressed) 0.88f else 0.50f),
                        ),
                    ),
                    LiquidGlassShapes.Capsule,
                )
        )
    }
}

/**
 * Apple iOS 26-inspired Liquid Glass Slider with thin track and elongated glass droplet thumb
 * that scales with spring physics while dragging.
 */
@Composable
fun LiquidGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    accessibilityLabel: String? = null,
) {
    val isDark = LegadoTheme.isDark
    val primary = LegadoTheme.colorScheme.primary
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f)

    fun snap(raw: Float): Float {
        val clamped = raw.coerceIn(valueRange)
        if (steps <= 0) return clamped
        val intervals = steps + 1
        return (valueRange.start + ((clamped - valueRange.start) / span * intervals).roundToInt() * span / intervals)
            .coerceIn(valueRange)
    }

    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)

    var trackWidthPx by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }

    val thumbScaleX by animateFloatAsState(
        targetValue = if (enabled && isDragging) 1.28f else 1f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 400f),
        label = "liquidSliderThumbScaleX",
    )
    val thumbScaleY by animateFloatAsState(
        targetValue = if (enabled && isDragging) 1.22f else 1f,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = 420f),
        label = "liquidSliderThumbScaleY",
    )
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val thumbWidth = 26.dp
    val thumbHeight = 18.dp
    val density = LocalDensity.current
    val thumbWidthPx = with(density) { thumbWidth.toPx() }
    val usableWidthPx = (trackWidthPx - thumbWidthPx).coerceAtLeast(1f)
    val thumbOffsetPx = (usableWidthPx * fraction).roundToInt()

    fun updateFromPx(xPx: Float) {
        val norm = ((xPx - thumbWidthPx / 2f) / usableWidthPx).coerceIn(0f, 1f)
        val next = snap(valueRange.start + norm * span)
        if (next != currentValue) currentOnValueChange(next)
    }

    val trackBg = if (isDark) Color.White.copy(alpha = 0.16f) else Color(0xFF787880).copy(alpha = 0.20f)
    val thumbTint by animateColorAsState(
        targetValue = if (enabled && isDragging) {
            if (isDark) Color.White.copy(alpha = 0.40f) else Color.White.copy(alpha = 0.58f)
        } else {
            Color.White
        },
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "liquidSliderThumbTint",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .onSizeChanged { trackWidthPx = it.width.toFloat() }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = { offset ->
                        isDragging = true
                        updateFromPx(offset.x)
                        tryAwaitRelease()
                        isDragging = false
                        currentOnFinished?.invoke()
                    }
                )
            }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        updateFromPx(offset.x)
                    },
                    onDragEnd = {
                        isDragging = false
                        currentOnFinished?.invoke()
                    },
                    onDragCancel = {
                        isDragging = false
                        currentOnFinished?.invoke()
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        updateFromPx(change.position.x)
                    }
                )
            }
            .onKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val inc = span / if (steps > 0) (steps + 1) else 20
                val next = when (event.key) {
                    Key.DirectionLeft, Key.DirectionDown -> snap(currentValue - inc)
                    Key.DirectionRight, Key.DirectionUp -> snap(currentValue + inc)
                    Key.MoveHome -> valueRange.start
                    Key.MoveEnd -> valueRange.endInclusive
                    else -> return@onKeyEvent false
                }
                if (next != currentValue) {
                    currentOnValueChange(next)
                    currentOnFinished?.invoke()
                }
                true
            }
            .focusable(enabled)
            .semantics {
                if (!accessibilityLabel.isNullOrBlank()) {
                    contentDescription = accessibilityLabel
                }
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange, steps)
                if (enabled) {
                    setProgress { target ->
                        val next = snap(target)
                        if (next == currentValue) {
                            false
                        } else {
                            currentOnValueChange(next)
                            currentOnFinished?.invoke()
                            true
                        }
                    }
                } else {
                    disabled()
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Inactive track
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(LiquidGlassShapes.Capsule)
                .background(trackBg)
        )
        // Active fill track
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceAtLeast(0.01f))
                .height(6.dp)
                .clip(LiquidGlassShapes.Capsule)
                .background(primary)
        )
        // Elongated Apple Liquid Glass droplet thumb (crisp white at rest, translucent liquid droplet on drag)
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetPx, 0) }
                .graphicsLayer {
                    scaleX = thumbScaleX
                    scaleY = thumbScaleY
                }
                .size(width = thumbWidth, height = thumbHeight)
                .shadow(
                    elevation = if (isDragging) 10.dp else 4.dp,
                    shape = LiquidGlassShapes.Capsule,
                    ambientColor = Color.Black.copy(alpha = 0.24f),
                    spotColor = Color.Black.copy(alpha = 0.24f),
                )
                .clip(LiquidGlassShapes.Capsule)
                .background(thumbTint, LiquidGlassShapes.Capsule)
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (isDragging) 0.78f else 0.20f),
                        0.45f to Color.White.copy(alpha = if (isDragging) 0.16f else 0.04f),
                        1f to primary.copy(alpha = if (isDragging) 0.14f else 0f),
                    ),
                    LiquidGlassShapes.Capsule,
                )
                .border(
                    BorderStroke(
                        if (isDragging) 1.0.dp else 0.70.dp,
                        Brush.linearGradient(
                            0.00f to Color.White,
                            0.48f to primary.copy(alpha = if (isDragging) 0.42f else 0.10f),
                            1.00f to Color.White.copy(alpha = if (isDragging) 0.92f else 0.65f),
                        )
                    ),
                    LiquidGlassShapes.Capsule,
                )
        )
    }
}

enum class LiquidGlassButtonStyle {
    Filled,
    Tonal,
    Outlined,
    Plain,
}

/**
 * Apple iOS 26 continuous-capsule button with spring press bounce and glass rim highlight.
 */
@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: LiquidGlassButtonStyle = LiquidGlassButtonStyle.Filled,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
    minHeight: Dp = 40.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val config = currentLiquidGlassConfig
    val isDark = LegadoTheme.isDark
    val primary = LegadoTheme.colorScheme.primary
    val interactionSource = remember { MutableInteractionSource() }

    val containerColor = when (style) {
        LiquidGlassButtonStyle.Filled -> primary
        LiquidGlassButtonStyle.Tonal -> primary.copy(alpha = if (isDark) 0.24f else 0.14f)
        LiquidGlassButtonStyle.Outlined -> config?.controlSurfaceTint ?: LegadoTheme.colorScheme.surfaceContainer
        LiquidGlassButtonStyle.Plain -> Color.Transparent
    }
    val contentColor = when (style) {
        LiquidGlassButtonStyle.Filled -> LegadoTheme.colorScheme.onPrimary
        LiquidGlassButtonStyle.Tonal, LiquidGlassButtonStyle.Plain -> primary
        LiquidGlassButtonStyle.Outlined -> LegadoTheme.colorScheme.onSurface
    }
    val borderStroke = when (style) {
        LiquidGlassButtonStyle.Filled -> BorderStroke(0.75.dp, Color.White.copy(alpha = 0.35f))
        LiquidGlassButtonStyle.Tonal -> BorderStroke(0.75.dp, primary.copy(alpha = if (isDark) 0.35f else 0.22f))
        LiquidGlassButtonStyle.Outlined -> BorderStroke(
            0.85.dp,
            config?.rimHighlightBrush() ?: Brush.linearGradient(
                listOf(LegadoTheme.colorScheme.outlineVariant, LegadoTheme.colorScheme.outlineVariant)
            ),
        )
        LiquidGlassButtonStyle.Plain -> null
    }

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = minHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .liquidGlassSpringPress(interactionSource, pressedScale = 0.94f, enabled = enabled)
            .clip(LiquidGlassShapes.Capsule)
            .background(containerColor, LiquidGlassShapes.Capsule)
            .then(if (borderStroke != null) Modifier.border(borderStroke, LiquidGlassShapes.Capsule) else Modifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}
