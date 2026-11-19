package io.legado.app.feature.reader.components.ripple

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.dp
import io.legado.app.feature.reader.PageSnapshotLayer
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageWindow
import io.legado.app.feature.reader.core.transition.ReaderTurnDirection

@Composable
internal fun HorizontalRipplePageStack(
    pages: ReaderPageWindow,
    direction: ReaderTurnDirection,
    progress: () -> Float,
    redrawSignal: State<Long>,
    baseLayer: GraphicsLayer,
    revealLayer: GraphicsLayer,
    pageContent: @Composable (ReaderPage) -> Unit,
) {
    val current = pages.current ?: return
    val fromRight = direction == ReaderTurnDirection.NEXT
    val target = if (fromRight) pages.next else pages.previous
    if (target == null) {
        pageContent(current)
        return
    }

    Box(Modifier.fillMaxSize()) {
        // Record each page once per content change. The wave only redraws the mask and its crests.
        PageSnapshotLayer(baseLayer, redrawSignal) { pageContent(current) }
        PageSnapshotLayer(revealLayer, redrawSignal) { pageContent(target) }
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val crest = Path()
            val reveal = Path()
            val crestShade = Stroke(10.dp.toPx())
            val crestLight = Stroke(2.dp.toPx())
            val echoShade = Stroke(3.dp.toPx())
            val echoLight = Stroke(1.dp.toPx())
            val maxBend = minOf(18.dp.toPx(), size.width * .05f)
            val entryEdge = if (fromRight) size.width else 0f
            val travelDirection = if (fromRight) -1f else 1f
            val echoSpacing = 10.dp.toPx()

            onDrawBehind {
                val fraction = progress().coerceIn(0f, 1f)
                if (fraction >= 1f) {
                    drawLayer(revealLayer)
                    return@onDrawBehind
                }
                drawLayer(baseLayer)
                if (fraction <= 0f) return@onDrawBehind

                val strength = 4f * fraction * (1f - fraction)
                val edge = entryEdge + travelDirection * size.width * fraction
                val bend = travelDirection * maxBend * strength
                val height = size.height
                crest.reset()
                crest.moveTo(edge - bend * .25f, 0f)
                crest.cubicTo(
                    edge - bend * .5f, height * .16f,
                    edge + bend * 1.4f, height * .27f,
                    edge + bend * .75f, height * .48f,
                )
                crest.cubicTo(
                    edge + bend * .36f, height * .64f,
                    edge - bend * .8f, height * .78f,
                    edge - bend * .3f, height,
                )

                reveal.reset()
                reveal.addPath(crest)
                reveal.lineTo(entryEdge, height)
                reveal.lineTo(entryEdge, 0f)
                reveal.close()
                clipPath(reveal) { drawLayer(revealLayer) }

                drawPath(crest, Color.Black, alpha = .15f * strength, style = crestShade)
                drawPath(crest, Color.White, alpha = .34f * strength, style = crestLight)
                // The two lighter ripples trail on the revealed side of the page.
                val trail = -travelDirection * echoSpacing
                translate(left = trail) {
                    drawPath(crest, Color.Black, alpha = .14f * strength, style = echoShade)
                    drawPath(crest, Color.White, alpha = .26f * strength, style = echoLight)
                }
                translate(left = 2.2f * trail) {
                    drawPath(crest, Color.Black, alpha = .07f * strength, style = echoShade)
                    drawPath(crest, Color.White, alpha = .13f * strength, style = echoLight)
                }
            }
        })
    }
}
