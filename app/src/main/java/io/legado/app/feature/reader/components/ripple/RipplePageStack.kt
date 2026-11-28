package io.legado.app.feature.reader.components.ripple

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.legado.app.feature.reader.PageSnapshotBitmapPool
import io.legado.app.feature.reader.PageSnapshotKey
import io.legado.app.feature.reader.PageSnapshotLayer
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageWindow
import io.legado.app.feature.reader.core.transition.ReaderTurnDirection
import io.legado.app.feature.reader.drawPageSnapshot
import io.legado.app.feature.reader.platform.ripple.RipplePageRenderer
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
internal fun RipplePageStack(
    pages: ReaderPageWindow,
    direction: ReaderTurnDirection,
    touchOrigin: Offset?,
    progress: () -> Float,
    redrawSignal: State<Long>,
    snapshots: PageSnapshotBitmapPool,
    baseLayer: GraphicsLayer,
    revealLayer: GraphicsLayer,
    snapshotKey: (ReaderPage, Int, Int) -> PageSnapshotKey,
    settled: (ReaderPage) -> Boolean,
    onReady: () -> Unit,
    pageContent: @Composable (ReaderPage) -> Unit,
) {
    val current = pages.current ?: return
    val target = if (direction == ReaderTurnDirection.NEXT) pages.next else pages.previous
    if (target == null) {
        pageContent(current)
        SideEffect(onReady)
        return
    }
    val revision = redrawSignal.value
    val latestOnReady by rememberUpdatedState(onReady)
    val waveClip = remember { Path() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
        val height = with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(1)
        val origin = Offset(
            (touchOrigin?.x ?: width * (if (direction == ReaderTurnDirection.NEXT) 0.94f else 0.06f))
                .coerceIn(0f, width.toFloat()),
            (touchOrigin?.y ?: height * 0.5f).coerceIn(0f, height.toFloat()),
        )
        val farthestCorner = hypot(maxOf(origin.x, width - origin.x), maxOf(origin.y, height - origin.y))
        val bandWidth = minOf(width, height) * 0.11f
        val currentKey = snapshotKey(current, width, height)
        val targetKey = snapshotKey(target, width, height)
        var currentBitmap by remember(currentKey, revision) { mutableStateOf(snapshots.get(currentKey)) }
        var targetBitmap by remember(targetKey, revision) { mutableStateOf(snapshots.get(targetKey)) }
        val pagesSettled = settled(current) && settled(target)
        var renderer by remember { mutableStateOf<RipplePageRenderer?>(null) }
        var rendererReady by remember(currentKey, targetKey, revision) { mutableStateOf(false) }
        LaunchedEffect(currentKey, targetKey, revision, pagesSettled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && pagesSettled && !rendererReady) {
                try {
                    if (currentBitmap == null) {
                        withFrameNanos { }
                        currentBitmap = snapshots.capture(baseLayer, currentKey, settled = true)
                    }
                    if (targetBitmap == null) {
                        withFrameNanos { }
                        targetBitmap = snapshots.capture(revealLayer, targetKey, settled = true)
                    }
                    val first = currentBitmap
                    val second = targetBitmap
                    if (first != null && second != null) {
                        val existing = renderer
                        if (existing != null) {
                            existing.updatePages(
                                first.asAndroidBitmap(), second.asAndroidBitmap(), width.toFloat(), height.toFloat(),
                            )
                        } else {
                            renderer = RipplePageRenderer(
                                first.asAndroidBitmap(), second.asAndroidBitmap(), width.toFloat(), height.toFloat(),
                            )
                        }
                        rendererReady = true
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: RuntimeException) {
                    Timber.tag("ReaderRipple").w(error, "Page snapshot shader unavailable")
                } catch (error: OutOfMemoryError) {
                    Timber.tag("ReaderRipple").w(error, "Page snapshots exceeded available memory")
                }
            }
            latestOnReady()
        }
        if (currentBitmap == null) PageSnapshotLayer(baseLayer, redrawSignal) { pageContent(current) }
        if (targetBitmap == null) PageSnapshotLayer(revealLayer, redrawSignal) { pageContent(target) }
        Canvas(Modifier.fillMaxSize()) {
            val fraction = progress().coerceIn(0f, 1f)
            if (fraction >= 1f) {
                drawPageSnapshot(targetBitmap, revealLayer, width, height)
                return@Canvas
            }
            val radius = (farthestCorner + 2f * bandWidth) * fraction - bandWidth
            if (fraction > 0f && rendererReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                renderer?.draw(drawContext.canvas.nativeCanvas, origin.x, origin.y, radius, bandWidth) == true
            ) return@Canvas

            // The same moving front works with recorded layers before capture or on an older device.
            drawPageSnapshot(currentBitmap, baseLayer, width, height)
            if (radius > 0f) {
                waveClip.reset()
                waveClip.addOval(Rect(origin, radius))
                clipPath(waveClip) { drawPageSnapshot(targetBitmap, revealLayer, width, height) }
                val intensity = 4f * fraction * (1f - fraction)
                drawCircle(Color.Black.copy(alpha = 0.14f * intensity), radius, origin, style = Stroke(2.dp.toPx()))
                val innerRadius = radius - bandWidth * 0.18f
                if (innerRadius > 0f) {
                    drawCircle(Color.White.copy(alpha = 0.18f * intensity), innerRadius, origin, style = Stroke(1.dp.toPx()))
                }
            }
        }
    }
}
