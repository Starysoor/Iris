package com.comfyremote.app.feature.generate

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.LayoutInflater
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.comfyremote.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

internal data class VideoPoster(val bitmap: Bitmap?, val durationMs: Long)

internal fun readVideoPoster(path: String, longestSide: Int): VideoPoster = runCatching {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(path)
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val size = if (rotation == 90 || rotation == 270) IntSize(height, width) else IntSize(width, height)
        val frame = if (size.width > 0 && size.height > 0) {
            val scale = (longestSide.toFloat() / maxOf(size.width, size.height)).coerceAtMost(1f)
            retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                (size.width * scale).roundToInt().coerceAtLeast(1), (size.height * scale).roundToInt().coerceAtLeast(1))
        } else null
        VideoPoster(frame, duration)
    } finally {
        retriever.release()
    }
}.getOrDefault(VideoPoster(null, 0L))

@OptIn(UnstableApi::class)
@Composable
internal fun ResultVideoPage(
    path: String,
    thumbnail: Bitmap?,
    viewport: IntSize,
    selected: Boolean,
    onOutsideTap: () -> Unit,
    onPlayer: (Player?) -> Unit,
    onFrame: (Bitmap, Rect, () -> Bitmap?) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val loadedPoster by produceState<Bitmap?>(null, path) {
        if (thumbnail == null) value = withContext(Dispatchers.IO) { readVideoPoster(path, 960).bitmap }
    }
    val poster = thumbnail ?: loadedPoster
    val player = remember(path, selected) { if (selected) ExoPlayer.Builder(context).build() else null }
    val playerChanged by rememberUpdatedState(onPlayer)
    val outside by rememberUpdatedState(onOutsideTap)
    var view by remember(player) { mutableStateOf<PlayerView?>(null) }
    var videoSize by remember(player) { mutableStateOf(IntSize.Zero) }
    var rendered by remember(player) { mutableStateOf(false) }
    var failed by remember(player) { mutableStateOf(false) }
    if (player != null) DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { rendered = true }
            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = IntSize((size.width * size.pixelWidthHeightRatio).roundToInt(), size.height)
            }
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.prepare()
        player.play()
        playerChanged(player)
        onDispose {
            lifecycle.removeObserver(observer)
            playerChanged(null)
            player.release()
        }
    }
    val intrinsic = poster?.let { IntSize(it.width, it.height) } ?: videoSize
    val bounds = fittedMediaBounds(intrinsic, viewport)
    fun capture(): Bitmap? {
        val texture = view?.videoSurfaceView as? TextureView ?: return null
        if (!rendered || !texture.isAvailable || texture.width == 0 || texture.height == 0) return null
        val scale = (900f / maxOf(texture.width, texture.height)).coerceAtMost(1f)
        return runCatching {
            texture.getBitmap((texture.width * scale).roundToInt().coerceAtLeast(1), (texture.height * scale).roundToInt().coerceAtLeast(1))
        }.getOrNull()
    }
    if (selected && poster != null && !bounds.isEmpty) SideEffect { onFrame(poster, bounds, ::capture) }
    val previewAlpha by animateFloatAsState(
        if (rendered) 0f else 1f,
        animationSpec = if (ValueAnimator.areAnimatorsEnabled()) tween(130) else snap(),
        label = "Video first frame",
    )
    Box(Modifier.fillMaxSize().pointerInput(bounds, player) {
        detectTapGestures { point ->
            if (!bounds.contains(point)) outside()
            else if (player != null) {
                if (player.playWhenReady) player.pause() else player.play()
            }
        }
    }, contentAlignment = Alignment.Center) {
        if (!bounds.isEmpty) {
            val density = LocalDensity.current
            Box(Modifier.align(Alignment.TopStart)
                .offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
                .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })) {
                if (player != null) AndroidView(
                    factory = { ctx ->
                        (LayoutInflater.from(ctx).inflate(R.layout.result_video_preview, null) as PlayerView).also {
                            it.player = player
                            view = it
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { it.player = null },
                )
                if (poster != null && previewAlpha > 0f) {
                    val image = remember(poster) { poster.asImageBitmap() }
                    Image(image, null, Modifier.fillMaxSize().graphicsLayer { alpha = previewAlpha }, contentScale = ContentScale.Fit)
                }
            }
        }
        if (failed) {
            Text(stringResource(R.string.gen_viewer_unavailable), color = MaterialTheme.colorScheme.error)
        } else if (selected && poster == null && !rendered) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
internal fun ResultVideoControls(player: Player, modifier: Modifier = Modifier) {
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var duration by remember(player) { mutableStateOf(0L) }
    var position by remember(player) { mutableStateOf(0L) }
    var previewPosition by remember(player) { mutableStateOf<Long?>(null) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            duration = player.duration.coerceAtLeast(0L)
            position = player.currentPosition.coerceAtLeast(0L)
            delay(200)
        }
    }
    val current = previewPosition ?: position
    val seekLabel = stringResource(R.string.gen_video_seek)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { if (playing) player.pause() else player.play() }) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                stringResource(if (playing) R.string.gen_video_pause else R.string.gen_video_play))
        }
        Slider(
            value = if (duration > 0L) (current.toFloat() / duration).coerceIn(0f, 1f) else 0f,
            onValueChange = { previewPosition = (it * duration).toLong() },
            onValueChangeFinished = { previewPosition?.let(player::seekTo); previewPosition = null },
            enabled = duration > 0L,
            modifier = Modifier.weight(1f).semantics { contentDescription = seekLabel },
        )
        Text("${mediaTime(current)} / ${mediaTime(duration)}", style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

internal fun mediaTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
