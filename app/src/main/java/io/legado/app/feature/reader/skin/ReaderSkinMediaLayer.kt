package io.legado.app.feature.reader.skin

import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import io.legado.app.domain.model.skin.ReadingSkinArtPlacement
import io.legado.app.domain.model.skin.ReadingSkinMediaKind
import java.io.File

/**
 * Renders user-supplied custom skin media:
 * - Static PNG / JPG / WebP
 * - Animated GIF / Animated WebP (via global Coil3 AnimatedImageDecoder / GifDecoder)
 * - Muted, hardware-accelerated looping MP4 / WebM video (via Media3 ExoPlayer + TextureView)
 *
 * Uses soft radial edge feathering when placed in [ReadingSkinArtPlacement.TopRight] or
 * [ReadingSkinArtPlacement.BottomRight] so rectangular art melts organically into the paper.
 */
@Composable
fun ReaderSkinCustomMediaLayer(
    mediaFile: File,
    mediaKind: ReadingSkinMediaKind,
    placement: ReadingSkinArtPlacement,
    alphaProvider: () -> Float,
    shouldPlay: Boolean,
    modifier: Modifier = Modifier,
) {
    val edgeFeatherModifier = when (placement) {
        ReadingSkinArtPlacement.TopRight -> Modifier
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = alphaProvider().coerceIn(0f, 1f)
            }
            .drawWithContent {
                drawContent()
                // Radial feather mask fading softly from upper-right corner into transparent
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black,
                            0.55f to Color.Black.copy(alpha = 0.85f),
                            0.84f to Color.Black.copy(alpha = 0.25f),
                            1.0f to Color.Transparent,
                        ),
                        center = Offset(size.width * 0.82f, size.height * 0.20f),
                        radius = maxOf(size.width, size.height) * 0.92f,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }

        ReadingSkinArtPlacement.BottomRight -> Modifier
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = alphaProvider().coerceIn(0f, 1f)
            }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black,
                            0.55f to Color.Black.copy(alpha = 0.85f),
                            0.84f to Color.Black.copy(alpha = 0.25f),
                            1.0f to Color.Transparent,
                        ),
                        center = Offset(size.width * 0.82f, size.height * 0.80f),
                        radius = maxOf(size.width, size.height) * 0.92f,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }

        ReadingSkinArtPlacement.FullScreen -> Modifier.graphicsLayer {
            alpha = alphaProvider().coerceIn(0f, 1f)
        }
    }

    val boxAlignment = when (placement) {
        ReadingSkinArtPlacement.TopRight -> Alignment.TopEnd
        ReadingSkinArtPlacement.BottomRight -> Alignment.BottomEnd
        ReadingSkinArtPlacement.FullScreen -> Alignment.Center
    }

    val sizeFractionModifier = when (placement) {
        ReadingSkinArtPlacement.FullScreen -> Modifier.fillMaxSize()
        ReadingSkinArtPlacement.TopRight,
        ReadingSkinArtPlacement.BottomRight,
        -> Modifier.fillMaxSize(0.62f)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .align(boxAlignment)
                .then(sizeFractionModifier)
                .then(edgeFeatherModifier),
        ) {
            when (mediaKind) {
                ReadingSkinMediaKind.LoopVideo -> {
                    LoopingMutedVideoSurface(
                        videoFile = mediaFile,
                        shouldPlay = shouldPlay,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                ReadingSkinMediaKind.StaticImage,
                ReadingSkinMediaKind.AnimatedImage,
                -> {
                    val context = LocalContext.current
                    val request = remember(mediaFile.absolutePath, mediaFile.lastModified()) {
                        ImageRequest.Builder(context)
                            .data(mediaFile)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun LoopingMutedVideoSurface(
    videoFile: File,
    shouldPlay: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> lifecycleResumed = true
                Lifecycle.Event.ON_PAUSE -> lifecycleResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val player = remember(videoFile.absolutePath) {
        ExoPlayer.Builder(context)
            // Never take audio focus so TTS read-aloud and background music are completely undisturbed
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(Uri.fromFile(videoFile)))
                prepare()
            }
    }

    LaunchedEffect(player, shouldPlay, lifecycleResumed) {
        val active = shouldPlay && lifecycleResumed
        player.playWhenReady = active
        if (!active && player.isPlaying) {
            player.pause()
        }
    }

    DisposableEffect(player) {
        onDispose {
            runCatching {
                player.clearVideoSurface()
                player.release()
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                player.setVideoTextureView(this)
            }
        },
        update = { view ->
            player.setVideoTextureView(view)
        },
        modifier = modifier,
    )
}
