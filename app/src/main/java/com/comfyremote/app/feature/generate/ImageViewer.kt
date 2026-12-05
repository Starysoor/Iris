package com.comfyremote.app.feature.generate

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.media3.common.Player
import com.comfyremote.app.R
import com.comfyremote.app.data.media.MediaTypeResolver
import com.comfyremote.app.data.media.GallerySaveFeedback
import com.comfyremote.app.data.media.GallerySavePhase
import com.comfyremote.app.data.media.decodeSampled
import com.comfyremote.app.ui.AppStrings
import com.comfyremote.app.ui.LocalAppSettings
import com.comfyremote.app.ui.components.ControlBackdrop
import com.comfyremote.app.ui.components.IrisControlSurface
import com.comfyremote.app.ui.components.animates
import com.comfyremote.app.ui.components.rememberDialogControlBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min

fun stripMarkdown(markdown: String): String = markdown
    .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
    .replace("**", "")
    .replace(Regex("`(.*?)`"), "$1")
    .replace(Regex("\\[(.*?)]\\(.*?\\)"), "$1")
    .trim()

// The dedicated media viewers use a dark backdrop and matching controls.
private val ViewerBackdrop = Color.Black
private val ViewerForeground = Color.White

@Composable
private fun ViewerButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    grouped: Boolean = false,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        if (grouped) {
            Icon(icon, description, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
        } else {
            Surface(shape = CircleShape, color = ViewerBackdrop.copy(alpha = 0.45f)) {
                Icon(icon, description, tint = ViewerForeground, modifier = Modifier.padding(8.dp).size(20.dp))
            }
        }
    }
}

@Composable
private fun ViewerActions(
    onClose: () -> Unit,
    onSave: (() -> Unit)?,
    onShare: (() -> Unit)?,
    modifier: Modifier = Modifier,
    saving: Boolean = false,
) {
    Row(modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        onShare?.let { ViewerButton(Icons.Outlined.Share, stringResource(R.string.action_share), it) }
        onSave?.let { ViewerButton(Icons.Outlined.SaveAlt, stringResource(R.string.action_save), it, enabled = !saving) }
        ViewerButton(Icons.Outlined.Close, stringResource(R.string.action_close), onClose)
    }
}

@Composable
private fun ResultViewerActions(
    onClose: () -> Unit,
    onShare: () -> Unit,
    onDetails: (() -> Unit)?,
    onAddToProject: (() -> Unit)?,
    backdrop: ControlBackdrop?,
    modifier: Modifier = Modifier,
) {
    var more by remember { mutableStateOf(false) }
    IrisControlSurface(modifier.padding(8.dp), shape = CircleShape, backdrop = backdrop) {
        Row {
            Box {
                ViewerButton(Icons.Outlined.MoreHoriz, stringResource(R.string.action_more), { more = true }, grouped = true)
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_share)) }, onClick = {
                        more = false
                        onShare()
                    })
                    onAddToProject?.let { add ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.history_add_to_project)) }, onClick = {
                            more = false
                            add()
                        })
                    }
                    onDetails?.let { open ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.gen_viewer_details)) }, onClick = {
                            more = false
                            open()
                        })
                    }
                }
            }
            ViewerButton(Icons.Outlined.Close, stringResource(R.string.action_close), onClose, grouped = true)
        }
    }
}

/** Render inside the Dialog window; screen-level Snackbars sit underneath it. */
@Composable
private fun ViewerSaveFeedback(feedback: GallerySaveFeedback?, modifier: Modifier = Modifier) {
    if (feedback == null) return
    Surface(
        modifier = modifier.padding(horizontal = 20.dp),
        shape = MaterialTheme.shapes.medium,
        color = ViewerBackdrop.copy(alpha = 0.84f),
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val label = when (feedback.phase) {
                GallerySavePhase.SAVING -> stringResource(
                    R.string.gallery_saving_progress,
                    ((feedback.progress ?: 0f) * 100f).toInt().coerceIn(0, 100),
                )
                GallerySavePhase.SUCCEEDED -> stringResource(R.string.gallery_saved)
                GallerySavePhase.FAILED -> stringResource(
                    R.string.gallery_save_failed,
                    feedback.error.orEmpty().take(160),
                )
            }
            Text(label, color = ViewerForeground, style = MaterialTheme.typography.bodyMedium)
            if (feedback.isSaving) {
                LinearProgressIndicator(
                    progress = { (feedback.progress ?: 0f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
fun ImageViewerDialog(
    bitmap: Bitmap,
    onClose: () -> Unit,
    onSave: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    saveFeedback: GallerySaveFeedback? = null,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(ViewerBackdrop)) {
            ZoomableImage(bitmap)
            ViewerActions(onClose, onSave, onShare, Modifier.align(Alignment.TopEnd), saving = saveFeedback?.isSaving == true)
            ViewerSaveFeedback(saveFeedback, Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp))
            Text(
                stringResource(R.string.gen_viewer_hint),
                color = ViewerForeground.copy(alpha = 0.6f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            )
        }
    }
}

@Composable
private fun ZoomableImage(
    bitmap: Bitmap,
    onOutsideTap: (() -> Unit)? = null,
    onFrame: ((Rect) -> Unit)? = null,
    onZoomChanged: (Boolean) -> Unit = {},
) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val zoomChanged by rememberUpdatedState(onZoomChanged)
    val outsideTap by rememberUpdatedState(onOutsideTap)
    val bounds = fittedImageBounds(bitmap, viewport, scale, offset)
    val currentBounds by rememberUpdatedState(bounds)
    if (onFrame != null && !bounds.isEmpty) SideEffect { onFrame(bounds) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        val fit = min(viewport.width.toFloat() / bitmap.width, viewport.height.toFloat() / bitmap.height)
        val limitX = ((bitmap.width * fit * scale - viewport.width) / 2).coerceAtLeast(0f)
        val limitY = ((bitmap.height * fit * scale - viewport.height) / 2).coerceAtLeast(0f)
        offset = Offset((offset.x + pan.x).coerceIn(-limitX, limitX), (offset.y + pan.y).coerceIn(-limitY, limitY))
        zoomChanged(scale > 1f)
    }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { viewport = it }
        .transformable(transform, canPan = { scale > 1f })
        .pointerInput(Unit) {
            detectTapGestures(
                onPress = { start ->
                    val dismiss = outsideTap
                    if (dismiss != null && !currentBounds.contains(start) && tryAwaitRelease()) dismiss()
                },
                onDoubleTap = { point ->
                    if (currentBounds.contains(point)) {
                        scale = if (scale > 1f) 1f else 2f
                        offset = Offset.Zero
                        zoomChanged(scale > 1f)
                    }
                },
            )
        },
    ) {
        Image(
            bitmap.asImageBitmap(), null,
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
            contentScale = ContentScale.Fit,
        )
    }
}

private data class ViewerImageFrame(
    val path: String,
    val bitmap: Bitmap,
    val bounds: Rect,
    val capture: (() -> Bitmap?)? = null,
)

/** Opens a whole batch at the tapped media. The source grid stays mounted beneath the dialog. */
@Composable
internal fun ResultMediaViewer(
    paths: List<String>,
    initialPath: String,
    onClose: () -> Unit,
    onSave: (String) -> Unit,
    onShare: (String) -> Unit,
    onUseImage: ((String) -> Unit)? = null,
    saveFeedback: GallerySaveFeedback? = null,
    transparentBackdrop: Boolean = false,
    thumbnailOrigin: ThumbnailOrigin? = null,
    onOriginCovered: (() -> Unit)? = null,
    controlsBottomOnScreen: Float? = null,
    onOpenDetails: ((String) -> Unit)? = null,
    onAddToProject: ((String) -> Unit)? = null,
) {
    if (initialPath !in paths) return
    val pager = rememberPagerState(initialPage = paths.indexOf(initialPath), pageCount = { paths.size })
    val imageBatch = remember(paths) { paths.size > 1 && paths.none(::isNonImageMedia) }
    val motionEnabled = LocalAppSettings.current.appearance.motion.animates
    val revealEnabled = imageBatch && motionEnabled && !transparentBackdrop
    val animateFromThumbnail = transparentBackdrop && motionEnabled && thumbnailOrigin != null
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val displayedPath = paths.getOrNull(pager.currentPage) ?: initialPath
    val feedback = saveFeedback?.takeIf { it.path == displayedPath }
    var zoomed by remember { mutableStateOf(false) }
    var readableImagePath by remember { mutableStateOf<String?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var overlayOrigin by remember { mutableStateOf<Offset?>(null) }
    var expanded by remember { mutableStateOf(!animateFromThumbnail) }
    var closing by remember { mutableStateOf(false) }
    var frame by remember { mutableStateOf<ViewerImageFrame?>(null) }
    var closingFrame by remember { mutableStateOf<ViewerImageFrame?>(null) }
    var playback by remember { mutableStateOf<Pair<String, Player>?>(null) }
    var afterClose by remember { mutableStateOf<(() -> Unit)?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var settleDrag by remember { mutableStateOf<Job?>(null) }
    val dragThreshold = with(LocalDensity.current) { 104.dp.toPx() }
    val scope = rememberCoroutineScope()
    fun dragScale(): Float = if (motionEnabled) 1f - 0.12f * (dragY / dragThreshold).coerceIn(0f, 1f) else 1f
    fun resetDrag() {
        settleDrag?.cancel()
        if (!motionEnabled) dragY = 0f
        else settleDrag = scope.launch {
            animate(dragY, 0f, animationSpec = tween(175, easing = FastOutSlowInEasing)) { value, _ -> dragY = value }
        }
    }
    val progress = remember { Animatable(0f) }
    val ready = overlayOrigin != null && viewport.width > 0 && viewport.height > 0
    val interactive = expanded && !closing
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    val closeViewer by rememberUpdatedState(onClose)
    fun finishClose() {
        val next = afterClose
        closeViewer()
        next?.invoke()
    }
    fun dismiss(goNext: (() -> Unit)? = null) {
        if (closing) return
        afterClose = goNext
        settleDrag?.cancel()
        val currentFrame = frame?.takeIf { it.path == displayedPath }
        playback?.second?.pause()
        if (animateFromThumbnail && ready && (!expanded || currentFrame != null)) {
            if (expanded && currentFrame != null) {
                val pageOffset = -pager.currentPageOffsetFraction * viewport.width * direction
                val bounds = currentFrame.bounds.translate(Offset(pageOffset, 0f))
                val pivot = Offset(viewport.width / 2f, viewport.height / 2f)
                val scale = dragScale()
                val drag = Offset(0f, dragY)
                closingFrame = currentFrame.copy(
                    bitmap = currentFrame.capture?.invoke() ?: currentFrame.bitmap,
                    bounds = Rect(pivot + (bounds.topLeft - pivot) * scale + drag, bounds.size * scale),
                    capture = null,
                )
            }
            closing = true
        } else {
            finishClose()
        }
    }
    val dismissNow by rememberUpdatedState<() -> Unit>({ dismiss() })
    val restoreDrag by rememberUpdatedState<() -> Unit>(::resetDrag)
    LaunchedEffect(ready, closing) {
        if (animateFromThumbnail && ready) {
            if (closing) {
                progress.animateTo(0f, tween(265, easing = FastOutSlowInEasing))
                finishClose()
            } else {
                onOriginCovered?.invoke()
                // Give the transparent window a frame at the thumbnail's actual bounds.
                withFrameNanos { }
                progress.animateTo(1f, tween(330, easing = FastOutSlowInEasing))
                expanded = true
            }
        }
    }
    Dialog(onDismissRequest = dismissNow, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogView = LocalView.current
        if (transparentBackdrop) TransparentViewerWindow()
        if (Build.VERSION.SDK_INT >= 34 && transparentBackdrop) {
            PredictiveBackHandler(enabled = !closing) { back ->
                settleDrag?.cancel()
                try {
                    back.collect { if (interactive && !zoomed && motionEnabled) dragY = it.progress * dragThreshold }
                    dismissNow()
                } catch (_: CancellationException) {
                    restoreDrag()
                }
            }
        }
        val controlBackdrop = if (transparentBackdrop) rememberDialogControlBackdrop() else null
        val backdrop = if (transparentBackdrop) Color.Transparent else ViewerBackdrop
        Box(Modifier.fillMaxSize().background(backdrop).onGloballyPositioned { coordinates ->
            if (transparentBackdrop) {
                viewport = coordinates.size
                overlayOrigin = coordinates.localToWindow(Offset.Zero) + dialogView.windowOriginOnScreen()
            }
        }) {
            if (interactive) AnimatedVisibility(
                visibleState = visibility,
                enter = if (transparentBackdrop || !motionEnabled) EnterTransition.None else fadeIn(tween(140)),
            ) {
                val dragToDismiss = if (transparentBackdrop && !zoomed) {
                    Modifier.pointerInput(dragThreshold) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var initial = 0f
                            val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, slop ->
                                if (slop > 0f) {
                                    initial = slop
                                    change.consume()
                                }
                            } ?: return@awaitEachGesture
                            settleDrag?.cancel()
                            dragY += initial
                            val finished = verticalDrag(drag.id) { change ->
                                dragY = (dragY + change.positionChange().y).coerceAtLeast(0f)
                                change.consume()
                            }
                            if (finished && dragY >= dragThreshold) dismissNow() else restoreDrag()
                        }
                    }
                } else Modifier
                HorizontalPager(
                    state = pager,
                    key = { paths[it] },
                    userScrollEnabled = !zoomed,
                    beyondViewportPageCount = if (imageBatch) 1 else 0,
                    modifier = Modifier.fillMaxSize().then(dragToDismiss).graphicsLayer {
                        scaleX = dragScale()
                        scaleY = scaleX
                        translationY = dragY
                    },
                ) { index ->
                    val path = paths[index]
                    if (transparentBackdrop && isVideoPath(path)) {
                        ResultVideoPage(
                            path = path,
                            thumbnail = thumbnailOrigin?.bitmap?.takeIf { path == initialPath },
                            viewport = viewport,
                            selected = index == pager.settledPage,
                            onOutsideTap = dismissNow,
                            onPlayer = { player ->
                                if (player != null) playback = path to player
                                else if (playback?.first == path) playback = null
                            },
                            onFrame = { bitmap, bounds, capture -> frame = ViewerImageFrame(path, bitmap, bounds, capture) },
                        )
                    } else if (isNonImageMedia(path)) {
                        if (index == pager.settledPage) TimedMediaViewer(path)
                    } else {
                        val decoded by produceState<Pair<Boolean, Bitmap?>>(false to null, path) {
                            value = true to withContext(Dispatchers.IO) { decodeSampled(path, 1800) }
                        }
                        val bitmap = decoded.second ?: thumbnailOrigin?.bitmap?.takeIf { path == initialPath && !decoded.first }
                        if (pager.currentPage == index) {
                            LaunchedEffect(path, decoded.second) { readableImagePath = path.takeIf { decoded.second != null } }
                        }
                        if (bitmap != null) {
                            // The last settled page stays in front through the entire drag/fling.
                            // currentPage changes at the midpoint; using it for z-order would pop.
                            val reveal = if (revealEnabled) {
                                Modifier.zIndex(if (pager.settledPage == index) 1f else 0f)
                                    .graphicsLayer {
                                        val anchor = pager.settledPage
                                        val drag = (pager.currentPage - anchor) + pager.currentPageOffsetFraction
                                        val layer = imageRevealTransform(index - anchor, drag)
                                        scaleX = layer.scale
                                        scaleY = layer.scale
                                        translationX = layer.shiftInWidths * size.width * direction
                                    }
                            } else Modifier
                            Box(Modifier.fillMaxSize().then(reveal).background(backdrop)) {
                                ZoomableImage(
                                    bitmap,
                                    onOutsideTap = if (transparentBackdrop) dismissNow else null,
                                    onFrame = if (animateFromThumbnail && pager.currentPage == index && !closing) {
                                        { bounds -> frame = ViewerImageFrame(path, bitmap, bounds) }
                                    } else null,
                                ) { isZoomed ->
                                    if (pager.currentPage == index) zoomed = isZoomed
                                }
                            }
                        } else if (decoded.first) {
                            val dismissArea = if (transparentBackdrop) Modifier.pointerInput(Unit) {
                                detectTapGestures { dismissNow() }
                            } else Modifier
                            Box(Modifier.fillMaxSize().then(dismissArea), contentAlignment = Alignment.Center) {
                                Surface(color = ViewerBackdrop, shape = MaterialTheme.shapes.medium) {
                                    Text(stringResource(R.string.gen_viewer_unavailable), color = ViewerForeground,
                                        modifier = Modifier.padding(12.dp))
                                }
                            }
                        }
                    }
                }
            }
            val overlayPosition = overlayOrigin
            if (!interactive && ready && thumbnailOrigin != null && overlayPosition != null) {
                val bitmap = closingFrame?.bitmap ?: thumbnailOrigin.bitmap
                AnchoredImageTransition(
                    thumbnailOrigin, overlayPosition, bitmap,
                    closingFrame?.bounds ?: fittedImageBounds(bitmap, viewport),
                    progress = { progress.value },
                    modifier = Modifier.fillMaxSize(),
                    onOutsideTap = if (closing) null else dismissNow,
                )
            }
            if (interactive) {
                val bottomInset = if (overlayPosition != null && controlsBottomOnScreen != null) {
                    with(LocalDensity.current) { (overlayPosition.y + viewport.height - controlsBottomOnScreen).coerceAtLeast(0f).toDp() }
                } else 0.dp
                val actionForeground = if (transparentBackdrop) MaterialTheme.colorScheme.onSurface else ViewerForeground
                if (transparentBackdrop) {
                    ResultViewerActions(
                        onClose = dismissNow,
                        onShare = { onShare(displayedPath) },
                        onDetails = onOpenDetails?.let { open -> { dismiss { open(displayedPath) } } },
                        onAddToProject = onAddToProject?.let { add -> { dismiss { add(displayedPath) } } },
                        backdrop = controlBackdrop,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                } else ViewerActions(dismissNow, null, { onShare(displayedPath) }, Modifier.align(Alignment.TopEnd))
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ViewerSaveFeedback(feedback, Modifier.padding(bottom = 8.dp))
                    val actions: @Composable () -> Unit = {
                        Column(Modifier.padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            playback?.takeIf { it.first == displayedPath }?.second?.let { ResultVideoControls(it) }
                            if (paths.size > 1) {
                                Text(stringResource(R.string.gen_result_index, pager.currentPage + 1, paths.size),
                                    color = actionForeground, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                            }
                            val actionColors = ButtonDefaults.textButtonColors(contentColor = actionForeground)
                            Row {
                                TextButton(onClick = { onSave(displayedPath) }, enabled = feedback?.isSaving != true,
                                    modifier = Modifier.heightIn(min = 48.dp), colors = actionColors) { Text(stringResource(R.string.action_save)) }
                                if (onUseImage != null && readableImagePath == displayedPath) {
                                    TextButton(onClick = { onUseImage(displayedPath) },
                                        modifier = Modifier.heightIn(min = 48.dp), colors = actionColors) {
                                        Text(stringResource(R.string.gen_use_this_image))
                                    }
                                }
                            }
                        }
                    }
                    if (transparentBackdrop) IrisControlSurface(backdrop = controlBackdrop) { actions() }
                    else Surface(shape = MaterialTheme.shapes.large, color = ViewerBackdrop.copy(alpha = 0.75f)) { actions() }
                }
            }
        }
    }
}

fun shareImage(context: Context, path: String) {
    shareMedia(context, path)
}

fun shareMedia(context: Context, path: String) {
    val file = File(path)
    if (!file.isFile) return
    runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mediaMimeType(path)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, AppStrings.get(R.string.action_share)))
    }
}

fun isVideoPath(path: String): Boolean = MediaTypeResolver.isVideo(path)

fun isAudioPath(path: String): Boolean = MediaTypeResolver.isAudio(path)

fun isNonImageMedia(path: String): Boolean = isVideoPath(path) || isAudioPath(path)

fun mediaMimeType(path: String): String = MediaTypeResolver.mimeType(path)

/**
 * Square media thumbnail for images, videos (first frame + play badge) and
 * audio (waveform glyph). Rounded to `shapes.small`; callers may clip further.
 */
@Composable
fun MediaThumbnail(
    path: String,
    size: Dp,
    modifier: Modifier = Modifier,
    onThumbnailLoaded: ((Bitmap?) -> Unit)? = null,
) {
    val shape = MaterialTheme.shapes.small
    val placeholder = MaterialTheme.colorScheme.surfaceContainerHigh
    if (isAudioPath(path)) {
        Box(modifier.size(size).clip(shape).background(placeholder), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.GraphicEq,
                stringResource(R.string.gen_audio),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(minOf(size / 2, 48.dp)),
            )
        }
    } else if (isVideoPath(path)) {
        val poster by produceState<VideoPoster?>(null, path) {
            value = withContext(Dispatchers.IO) { readVideoPoster(path, (size.value * 3).toInt().coerceAtLeast(96)) }
        }
        val frame = poster?.bitmap
        if (onThumbnailLoaded != null) {
            LaunchedEffect(path, frame) { onThumbnailLoaded(frame) }
        }
        Box(modifier.size(size).clip(shape).background(placeholder), contentAlignment = Alignment.Center) {
            frame?.let {
                Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.scrim) {
                Icon(Icons.Filled.PlayArrow, null, tint = ViewerForeground, modifier = Modifier.padding(4.dp).size(22.dp))
            }
            poster?.durationMs?.takeIf { it > 0L }?.let { duration ->
                Surface(shape = MaterialTheme.shapes.small, color = ViewerBackdrop.copy(alpha = 0.78f),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp)) {
                    Text(mediaTime(duration), color = ViewerForeground, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                }
            }
        }
    } else {
        val bitmap by produceState<Bitmap?>(null, path) {
            value = withContext(Dispatchers.IO) { decodeSampled(path, (size.value * 3).toInt().coerceAtLeast(96)) }
        }
        if (onThumbnailLoaded != null) {
            LaunchedEffect(path, bitmap) { onThumbnailLoaded(bitmap) }
        }
        val loaded = bitmap
        if (loaded != null) {
            Image(loaded.asImageBitmap(), null, modifier.size(size).clip(shape), contentScale = ContentScale.Crop)
        } else {
            Box(modifier.size(size).clip(shape).background(placeholder))
        }
    }
}

/** Full-screen viewer that handles images and videos behind one entry point. */
@Composable
fun MediaViewerDialog(
    path: String,
    onClose: () -> Unit,
    onSave: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    saveFeedback: GallerySaveFeedback? = null,
) {
    // Never show a previous save's status for a different opened result.
    val feedback = saveFeedback?.takeIf { it.path == path }
    if (!isNonImageMedia(path)) {
        val bitmap by produceState<Bitmap?>(null, path) {
            value = withContext(Dispatchers.IO) { decodeSampled(path, 1800) }
        }
        bitmap?.let {
            ImageViewerDialog(bitmap = it, onClose = onClose, onSave = onSave, onShare = onShare, saveFeedback = feedback)
        }
        return
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(ViewerBackdrop)) {
            TimedMediaViewer(path)
            ViewerActions(onClose, onSave, onShare, Modifier.align(Alignment.TopEnd), saving = feedback?.isSaving == true)
            ViewerSaveFeedback(feedback, Modifier.align(Alignment.BottomCenter).padding(bottom = 52.dp))
        }
    }
}

@Composable
private fun TimedMediaViewer(path: String) {
    key(path) {
        AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    setVideoPath(path)
                    val controller = MediaController(context)
                    controller.setMediaPlayer(this)
                    setMediaController(controller)
                    setOnPreparedListener { player ->
                        player.isLooping = true
                        start()
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.stopPlayback() },
        )
    }
}
