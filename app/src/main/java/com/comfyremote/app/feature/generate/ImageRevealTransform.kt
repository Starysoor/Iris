package com.comfyremote.app.feature.generate

import kotlin.math.abs

internal data class ImageRevealTransform(val scale: Float = 1f, val shiftInWidths: Float = 0f)

private val RestingImage = ImageRevealTransform()

/**
 * Geometry for full-width, unspaced pager pages. [drag] is signed in pages from
 * the settled page, not from the closest page. The adjacent image is drawn
 * behind the outgoing image, and only that neighbor is shifted into view.
 */
internal fun imageRevealTransform(relativePage: Int, drag: Float): ImageRevealTransform {
    if (drag == 0f) return RestingImage
    val progress = abs(drag).coerceAtMost(1f)
    if (relativePage == 0) {
        return ImageRevealTransform(scale = 1f - 0.16f * progress)
    }
    val nextPage = if (drag > 0f) 1 else -1
    if (relativePage != nextPage) return RestingImage

    // At rest the neighbor must remain entirely outside the viewport. Ease
    // it underneath the current card early in the drag, then let it land
    // with no residual translation at the pager's normal snap point.
    val overlap = 0.76f * (progress * 5f).coerceAtMost(1f)
    return ImageRevealTransform(shiftInWidths = -nextPage * (1f - progress) * overlap)
}
