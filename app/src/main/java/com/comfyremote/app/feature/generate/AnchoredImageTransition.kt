package com.comfyremote.app.feature.generate

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.DialogWindowProvider
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class ThumbnailOrigin(
    val bitmap: Bitmap,
    val boundsOnScreen: Rect,
    val visibleOnScreen: Rect,
    val cornerRadius: Float,
)

internal fun View.windowOriginOnScreen(): Offset {
    val screen = IntArray(2).also(::getLocationOnScreen)
    val window = IntArray(2).also(::getLocationInWindow)
    return Offset((screen[0] - window[0]).toFloat(), (screen[1] - window[1]).toFloat())
}

@Composable
internal fun TransparentViewerWindow() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    DisposableEffect(window) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setWindowAnimations(0)
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        onDispose { }
    }
}

internal fun fittedImageBounds(
    bitmap: Bitmap,
    viewport: IntSize,
    zoom: Float = 1f,
    pan: Offset = Offset.Zero,
): Rect = fittedMediaBounds(IntSize(bitmap.width, bitmap.height), viewport, zoom, pan)

internal fun fittedMediaBounds(
    media: IntSize,
    viewport: IntSize,
    zoom: Float = 1f,
    pan: Offset = Offset.Zero,
): Rect {
    if (media.width <= 0 || media.height <= 0) return Rect.Zero
    val scale = min(viewport.width.toFloat() / media.width, viewport.height.toFloat() / media.height) * zoom
    val width = media.width * scale
    val height = media.height * scale
    val left = (viewport.width - width) / 2 + pan.x
    val top = (viewport.height - height) / 2 + pan.y
    return Rect(left, top, left + width, top + height)
}

/** The same centered crop used by the tile gradually opens to the whole image. */
@Composable
internal fun AnchoredImageTransition(
    origin: ThumbnailOrigin,
    overlayOrigin: Offset,
    bitmap: Bitmap,
    expandedBounds: Rect,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    onOutsideTap: (() -> Unit)? = null,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val original = remember(origin.bitmap) { origin.bitmap.asImageBitmap() }
    val thumbnail = origin.boundsOnScreen.translate(-overlayOrigin)
    val visibleThumbnail = origin.visibleOnScreen.translate(-overlayOrigin)
    val dismiss by rememberUpdatedState(onOutsideTap)
    val currentProgress by rememberUpdatedState(progress)
    val tapOutside = if (onOutsideTap != null) Modifier.pointerInput(thumbnail, expandedBounds) {
        detectTapGestures { point ->
            if (!lerp(thumbnail, expandedBounds, currentProgress()).contains(point)) dismiss?.invoke()
        }
    } else Modifier
    Canvas(modifier.then(tapOutside)) {
        val fraction = progress()
        val bounds = lerp(thumbnail, expandedBounds, fraction)
        val clip = lerp(visibleThumbnail, Rect(0f, 0f, size.width, size.height), fraction)
        val radius = CornerRadius(origin.cornerRadius * (1f - fraction))
        val outline = Path().apply { addRoundRect(RoundRect(bounds, radius)) }
        clipRect(clip.left, clip.top, clip.right, clip.bottom) {
            clipPath(outline) {
                drawCenteredCrop(image, bounds)
                // After paging, blend back to the tapped image just before it rejoins the grid.
                if (bitmap !== origin.bitmap && fraction < 0.22f) {
                    drawCenteredCrop(original, bounds, alpha = 1f - fraction / 0.22f)
                }
            }
        }
    }
}

private fun DrawScope.drawCenteredCrop(image: ImageBitmap, bounds: Rect, alpha: Float = 1f) {
    val scale = max(bounds.width / image.width, bounds.height / image.height)
    val width = (image.width * scale).roundToInt().coerceAtLeast(1)
    val height = (image.height * scale).roundToInt().coerceAtLeast(1)
    drawImage(
        image = image,
        dstOffset = IntOffset(
            (bounds.center.x - width / 2f).roundToInt(),
            (bounds.center.y - height / 2f).roundToInt(),
        ),
        dstSize = IntSize(width, height),
        alpha = alpha,
        filterQuality = FilterQuality.Medium,
    )
}
