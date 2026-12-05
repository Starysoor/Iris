package com.comfyremote.app.ui.components

import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.comfyremote.app.data.repository.GlassStrength
import com.comfyremote.app.data.repository.MotionStrength
import com.comfyremote.app.ui.Iris
import com.comfyremote.app.ui.LocalAppSettings
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine

internal data class ControlBackdrop(val bitmap: ImageBitmap, val screenBounds: Rect)

internal val Context.supportsControlBlur: Boolean
    get() = Build.VERSION.SDK_INT >= 31 && getSystemService(ActivityManager::class.java)?.isLowRamDevice != true

internal val MotionStrength.animates: Boolean
    get() = this != MotionStrength.OFF && ValueAnimator.areAnimatorsEnabled()

internal fun View.decorOriginOnScreen(): Offset {
    val screen = IntArray(2)
    val window = IntArray(2)
    getLocationOnScreen(screen)
    getLocationInWindow(window)
    return Offset((screen[0] - window[0]).toFloat(), (screen[1] - window[1]).toFloat())
}

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

/** Take a single small sample from the activity below a dialog; playback and scrolling never recapture it. */
@Composable
internal fun rememberDialogControlBackdrop(): ControlBackdrop? {
    val context = LocalContext.current
    val appearance = LocalAppSettings.current.appearance
    val window = remember(context) { context.hostActivity()?.window }
    val enabled = appearance.glass != GlassStrength.OFF && context.supportsControlBlur
    val backdrop by produceState<ControlBackdrop?>(null, window, enabled) {
        value = null
        if (!enabled || window == null) return@produceState
        withFrameNanos { }
        withFrameNanos { }
        val decor = window.decorView
        val width = decor.width
        val height = decor.height
        if (width <= 0 || height <= 0) return@produceState
        val origin = decor.decorOriginOnScreen()
        val bitmap = suspendCancellableCoroutine<Bitmap?> { continuation ->
            val sample = Bitmap.createBitmap((width / 4).coerceAtLeast(1), (height / 4).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(window, sample, { result ->
                    if (result == PixelCopy.SUCCESS && continuation.isActive) continuation.resume(sample)
                    else {
                        sample.recycle()
                        if (continuation.isActive) continuation.resume(null)
                    }
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                sample.recycle()
                continuation.resume(null)
            }
        }
        if (bitmap != null) value = ControlBackdrop(bitmap.asImageBitmap(), Rect(origin, androidx.compose.ui.geometry.Size(width.toFloat(), height.toFloat())))
    }
    return backdrop
}

@Composable
internal fun IrisControlSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    base: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    backdrop: ControlBackdrop? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val appearance = LocalAppSettings.current.appearance
    val scheme = MaterialTheme.colorScheme
    val dark = Iris.colors.isDark
    val canBlur = LocalContext.current.supportsControlBlur
    val strength = when (appearance.glass) {
        GlassStrength.OFF -> 0f
        GlassStrength.LIGHT -> 0.36f
        GlassStrength.STANDARD -> 0.67f
        GlassStrength.STRONG -> 1f
    }
    if (strength == 0f) {
        Box(modifier.clip(shape).background(base).border(1.dp, scheme.outlineVariant, shape), content = content)
        return
    }

    val tint = lerp(base, scheme.primaryContainer, 0.20f * strength)
    val minOpacity = if (canBlur) appearance.opacityPercent / 100f else 0.97f
    val opacity = lerpOpacity(minOpacity, strength)
    val chrome = Brush.verticalGradient(listOf(
        lerp(tint, if (dark) Color.White else scheme.primary, if (dark) 0.06f else 0.025f).copy(alpha = opacity),
        tint.copy(alpha = opacity),
    ))
    val edge = Brush.verticalGradient(listOf(
        if (dark) Color.White.copy(alpha = 0.13f + strength * 0.10f) else scheme.primary.copy(alpha = 0.18f + strength * 0.08f),
        scheme.outlineVariant,
    ))
    var origin by remember { mutableStateOf(Offset.Zero) }
    val view = LocalView.current
    val frameModifier = if (canBlur && backdrop != null) Modifier.onGloballyPositioned {
        origin = it.localToWindow(Offset.Zero) + view.decorOriginOnScreen()
    } else Modifier
    Box(modifier.then(frameModifier).clip(shape)) {
        if (canBlur && backdrop != null) {
            Canvas(Modifier.matchParentSize().blur((appearance.glassBlurDp * strength).dp, BlurredEdgeTreatment.Unbounded)) {
                val source = backdrop.screenBounds
                drawImage(
                    backdrop.bitmap,
                    dstOffset = IntOffset((source.left - origin.x).roundToInt(), (source.top - origin.y).roundToInt()),
                    dstSize = IntSize(source.width.roundToInt().coerceAtLeast(1), source.height.roundToInt().coerceAtLeast(1)),
                )
            }
        }
        Box(Modifier.matchParentSize().background(chrome).border(1.dp, edge, shape))
        content()
    }
}

private fun lerpOpacity(minimum: Float, strength: Float) = 1f - (1f - minimum) * strength

/** The indicator moves across equal navigation slots while their hit targets and labels stay still. */
@Composable
internal fun IrisNavigationSurface(
    selectedIndex: Int,
    count: Int,
    modifier: Modifier = Modifier,
    indicatorTop: Dp = 12.dp,
    indicatorHeight: Dp = 32.dp,
    backdrop: ControlBackdrop? = null,
    content: @Composable () -> Unit,
) {
    val motion = LocalAppSettings.current.appearance.motion
    val animated = motion.animates
    val position by animateFloatAsState(
        selectedIndex.toFloat(),
        animationSpec = if (animated) tween(240, easing = FastOutSlowInEasing) else snap(),
        label = "navigation selection",
    )
    val colors = Iris.colors
    val scheme = MaterialTheme.colorScheme
    IrisControlSurface(modifier, RectangleShape, scheme.surfaceContainerLow, backdrop) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (selectedIndex in 0 until count) {
                val slot = maxWidth / count
                val width = minOf(slot - 8.dp, 64.dp).coerceAtLeast(1.dp)
                val stretch = if (animated && motion == MotionStrength.STANDARD) {
                    (abs(selectedIndex - position) * 0.18f).coerceAtMost(0.18f)
                } else 0f
                val capsuleWidth = minOf(width * (1f + stretch), slot)
                val fill = Brush.horizontalGradient(colors.brandColors.map { lerp(scheme.primaryContainer, it, 0.13f) })
                Box(Modifier.align(Alignment.TopStart)
                    .offset(x = slot * position + (slot - capsuleWidth) / 2, y = indicatorTop)
                    .size(capsuleWidth, indicatorHeight)
                    .background(fill, CircleShape))
            }
            content()
        }
    }
}
