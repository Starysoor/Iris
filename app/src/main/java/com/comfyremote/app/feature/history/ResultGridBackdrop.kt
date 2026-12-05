package com.comfyremote.app.feature.history

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.comfyremote.app.ui.LocalAppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Soften the result grid while keeping the dialog's media and actions in their own sharp layer. */
@Composable
internal fun ResultGridBackdrop(
    previewOpen: Boolean,
    modifier: Modifier = Modifier,
    radius: Dp = LocalAppSettings.current.appearance.previewBlurDp.dp,
    grid: @Composable (Modifier) -> Unit,
) {
    Box(modifier) {
        if (Build.VERSION.SDK_INT >= 31) {
            grid(Modifier.fillMaxSize().blur(if (previewOpen) radius else 0.dp))
        } else {
            var bounds by remember { mutableStateOf<Rect?>(null) }
            val window = LocalContext.current.activityWindow()
            val captureBounds = bounds
            val backdrop by produceState<Bitmap?>(null, previewOpen, radius, captureBounds, window) {
                value = null
                if (previewOpen && radius > 0.dp && window != null && captureBounds != null) {
                    // Wait for the underlying window to draw the grid with its tapped tile lifted.
                    withFrameNanos { }
                    withFrameNanos { }
                    val sample = copyGrid(window, captureBounds)
                    if (sample != null) value = withContext(Dispatchers.Default) { soften(sample, radius.value) }
                }
            }
            grid(Modifier.fillMaxSize().onGloballyPositioned { coordinates ->
                val area = coordinates.boundsInWindow()
                bounds = Rect(area.left.roundToInt(), area.top.roundToInt(), area.right.roundToInt(), area.bottom.roundToInt())
                    .takeUnless(Rect::isEmpty)
            })
            if (previewOpen && radius > 0.dp) backdrop?.let { bitmap ->
                val image = remember(bitmap) { bitmap.asImageBitmap() }
                Image(image, null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
            }
        }
    }
}

private tailrec fun Context.activityWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.activityWindow()
    else -> null
}

private suspend fun copyGrid(window: Window, area: Rect): Bitmap? = suspendCancellableCoroutine { continuation ->
    val image = Bitmap.createBitmap((area.width() / 4).coerceAtLeast(1), (area.height() / 4).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    try {
        PixelCopy.request(window, area, image, { status ->
            if (status == PixelCopy.SUCCESS && continuation.isActive) continuation.resume(image)
            else {
                image.recycle()
                if (continuation.isActive) continuation.resume(null)
            }
        }, Handler(Looper.getMainLooper()))
    } catch (_: IllegalArgumentException) {
        image.recycle()
        continuation.resume(null)
    }
}

private fun soften(image: Bitmap, radius: Float): Bitmap {
    val width = image.width
    val height = image.height
    val pixels = IntArray(width * height)
    val horizontal = IntArray(pixels.size)
    image.getPixels(pixels, 0, width, 0, 0, width, height)
    val reach = (radius / 3).roundToInt().coerceIn(1, 6)
    blurLines(pixels, horizontal, width, height, 1, width, reach)
    blurLines(horizontal, pixels, height, width, width, 1, reach)
    image.setPixels(pixels, 0, width, 0, 0, width, height)
    return image
}

private fun blurLines(input: IntArray, output: IntArray, length: Int, lines: Int, step: Int, stride: Int, reach: Int) {
    val count = reach * 2 + 1
    for (line in 0 until lines) {
        val start = line * stride
        var red = 0
        var green = 0
        var blue = 0
        for (i in -reach..reach) {
            val pixel = input[start + i.coerceIn(0, length - 1) * step]
            red += pixel shr 16 and 255
            green += pixel shr 8 and 255
            blue += pixel and 255
        }
        for (i in 0 until length) {
            output[start + i * step] = (255 shl 24) or ((red / count) shl 16) or ((green / count) shl 8) or (blue / count)
            val remove = input[start + (i - reach).coerceAtLeast(0) * step]
            val add = input[start + (i + reach + 1).coerceAtMost(length - 1) * step]
            red += (add shr 16 and 255) - (remove shr 16 and 255)
            green += (add shr 8 and 255) - (remove shr 8 and 255)
            blue += (add and 255) - (remove and 255)
        }
    }
}
