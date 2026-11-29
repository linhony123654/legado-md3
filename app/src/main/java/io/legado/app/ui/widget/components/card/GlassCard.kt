package io.legado.app.ui.widget.components.card

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.theme.currentLiquidGlassConfig
import io.legado.app.ui.widget.components.AppContainerBackgroundType
import io.legado.app.ui.widget.components.appContainerBackground
import io.legado.app.ui.widget.components.liquidglass.LiquidGlassShapes
import io.legado.app.ui.widget.components.liquidglass.liquidGlassCard
import io.legado.app.ui.widget.components.liquidglass.liquidGlassSpringPress
import io.legado.app.ui.widget.components.liquidglass.resolveLiquidGlassCardTint
import top.yukonga.miuix.kmp.basic.CardDefaults as MiuixCardDefaults
import ui.feice.mochi.shape.MochiRoundedRectangle

/** 紧凑方卡（TinySettingItem 等）的圆角，卡片与菜单触发的裁剪形状共用。 */
val CompactCardCornerRadius: Dp = 12.dp

/**
 * [BaseCard] 系列卡片实际采用的形状。
 *
 * 半径受「覆盖卡片圆角」设置控制，Mochi / LiquidGlass 引擎下换成连续曲率轮廓。紧凑菜单入口的
 * `triggerShape` 必须取这份解析结果：写死一个 dp 值会在主题覆盖或 Mochi 下裁错波纹。
 */
@Composable
@ReadOnlyComposable
fun resolveBaseCardShape(cornerRadius: Dp = MiuixCardDefaults.CornerRadius): Shape {
    val themeSettings = LocalAppUiConfiguration.current.theme
    val composeEngine = LegadoTheme.composeEngine
    val resolvedCornerRadius = when {
        themeSettings.overrideBaseCardCornerRadius -> themeSettings.baseCardCornerRadius.dp
        composeEngine == ComposeEngine.LiquidGlass && cornerRadius == MiuixCardDefaults.CornerRadius -> 20.dp
        else -> cornerRadius
    }
    return if (composeEngine == ComposeEngine.Mochi) {
        MochiRoundedRectangle(resolvedCornerRadius)
    } else if (composeEngine == ComposeEngine.LiquidGlass) {
        LiquidGlassShapes.card(resolvedCornerRadius)
    } else {
        RoundedCornerShape(resolvedCornerRadius)
    }
}

@Composable
private fun BaseCardContent(
    modifier: Modifier = Modifier,
    shape: Shape,
    useItemBackground: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!useItemBackground) {
        Column(modifier = modifier, content = content)
        return
    }

    Box(modifier = modifier) {
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .appContainerBackground(type = AppContainerBackgroundType.Item)
        )
        Column(content = content)
    }
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
private fun BaseCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    cornerRadius: Dp = MiuixCardDefaults.CornerRadius,
    containerColor: Color? = null,
    contentColor: Color? = null,
    elevation: Dp = 0.dp,
    border: BorderStroke? = null,
    /**
     * 只在全局"覆盖卡片边框"打开时改写边框**颜色**（粗细默认仍跟全局，可用 [forcedBorderWidthExtra] 加粗）；
     * null（默认）= 完全按原逻辑，全局覆盖分支用配置色。
     * 用于"颜色必须赢"的标识（如阅读主题里"正在使用"的主色框，不能被全局色吃掉）。
     */
    forcedBorderColor: Color? = null,
    /**
     * 只在全局"覆盖卡片边框"打开时，在全局粗细之上再加粗这么多（全局 1dp + 1dp ⇒ 2dp）。
     * 用于"连粗细也要和全局框区分开"的标识。默认 0.dp = 不加粗。
     */
    forcedBorderWidthExtra: Dp = 0.dp,
    alpha: Float = 1f,
    useItemBackground: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val themeSettings = LocalAppUiConfiguration.current.theme
    val isTransparent = containerColor == Color.Transparent
    val resolvedShape = resolveBaseCardShape(cornerRadius)
    val isLiquidGlass = LegadoTheme.composeEngine == ComposeEngine.LiquidGlass
    val liquidConfig = currentLiquidGlassConfig
    val resolvedContainerColor = if (isLiquidGlass && liquidConfig != null && !isTransparent) {
        resolveLiquidGlassCardTint(liquidConfig, containerColor, alpha)
    } else {
        (containerColor ?: LegadoTheme.colorScheme.surfaceContainer)
            .let { it.copy(alpha = it.alpha * alpha) }
    }
    val resolvedBorder = if (themeSettings.overrideBaseCardBorder) {
        val configuredColor = if (LegadoTheme.isDark) {
            themeSettings.baseCardBorderColorNight
        } else {
            themeSettings.baseCardBorderColor
        }
        BorderStroke(
            themeSettings.baseCardBorderWidth.dp + forcedBorderWidthExtra,
            // 调用方点名要的颜色优先（"正在使用"的主色框不能被全局色吃掉）
            forcedBorderColor
                ?: configuredColor.takeIf { it != 0 }?.let(::Color)
                ?: LegadoTheme.colorScheme.outlineVariant
        )
    } else {
        border
    }
    if (isLiquidGlass && liquidConfig != null && !isTransparent) {
        val pressInteraction = if (onClick != null || onLongClick != null) {
            interactionSource ?: remember { MutableInteractionSource() }
        } else {
            null
        }
        val glassModifier = modifier
            .then(
                if (pressInteraction != null) {
                    Modifier.liquidGlassSpringPress(pressInteraction, pressedScale = 0.985f)
                } else {
                    Modifier
                }
            )
            .liquidGlassCard(
                shape = resolvedShape,
                tintColor = resolvedContainerColor,
                border = resolvedBorder,
                elevation = if (elevation > 0.dp) elevation else 4.dp,
            )
            .then(
                if (pressInteraction != null) {
                    Modifier.combinedClickable(
                        interactionSource = pressInteraction,
                        indication = LocalIndication.current,
                        onClick = { onClick?.invoke() },
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier
                }
            )
        Surface(
            modifier = glassModifier,
            shape = resolvedShape,
            color = Color.Transparent,
            contentColor = contentColor ?: LegadoTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            BaseCardContent(
                shape = resolvedShape,
                useItemBackground = useItemBackground,
                content = content,
            )
        }
        return
    }
    val clickableModifier = if (onClick != null || onLongClick != null) {
        if (interactionSource != null) {
            modifier
                .clip(resolvedShape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = { onClick?.invoke() },
                    onLongClick = onLongClick,
                )
        } else {
            modifier
                .clip(resolvedShape)
                .combinedClickable(
                    onClick = { onClick?.invoke() },
                    onLongClick = onLongClick,
                )
        }
    } else {
        modifier
    }
    Surface(
        modifier = clickableModifier,
        shape = resolvedShape,
        color = if (isTransparent) Color.Transparent else resolvedContainerColor,
        contentColor = contentColor ?: LegadoTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = elevation,
        border = resolvedBorder
    ) {
        BaseCardContent(
            shape = resolvedShape,
            useItemBackground = useItemBackground,
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    cornerRadius: Dp = MiuixCardDefaults.CornerRadius,
    containerColor: Color? = null,
    contentColor: Color? = null,
    elevation: Dp = 0.dp,
    border: BorderStroke? = null,
    /** 见 [BaseCard.forcedBorderColor]：只在全局覆盖边框时改写颜色，宽度不占空间、也不影响布局 */
    forcedBorderColor: Color? = null,
    /** 见 [BaseCard.forcedBorderWidthExtra]：全局覆盖边框时在全局粗细之上再加粗 */
    forcedBorderWidthExtra: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    BaseCard(
        modifier = modifier,
        onClick = onClick,
        onLongClick = onLongClick,
        cornerRadius = cornerRadius,
        containerColor = containerColor,
        contentColor = contentColor,
        elevation = elevation,
        border = border,
        forcedBorderColor = forcedBorderColor,
        forcedBorderWidthExtra = forcedBorderWidthExtra,
        alpha = LocalAppUiConfiguration.current.theme.containerOpacity / 100f,
        useItemBackground = true,
        content = content
    )
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun NormalCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    cornerRadius: Dp = MiuixCardDefaults.CornerRadius,
    containerColor: Color? = null,
    contentColor: Color? = null,
    elevation: Dp = 0.dp,
    border: BorderStroke? = null,
    /** 见 [BaseCard.forcedBorderColor]：只在全局覆盖边框时改写颜色，宽度不占空间、也不影响布局 */
    forcedBorderColor: Color? = null,
    /** 见 [BaseCard.forcedBorderWidthExtra]：全局覆盖边框时在全局粗细之上再加粗 */
    forcedBorderWidthExtra: Dp = 0.dp,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    BaseCard(
        modifier = modifier,
        onClick = onClick,
        onLongClick = onLongClick,
        cornerRadius = cornerRadius,
        containerColor = containerColor,
        contentColor = contentColor,
        elevation = elevation,
        border = border,
        forcedBorderColor = forcedBorderColor,
        forcedBorderWidthExtra = forcedBorderWidthExtra,
        alpha = 1f,
        useItemBackground = false,
        interactionSource = interactionSource,
        content = content
    )
}
