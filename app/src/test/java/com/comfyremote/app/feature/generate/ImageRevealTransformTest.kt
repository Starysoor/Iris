package com.comfyremote.app.feature.generate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageRevealTransformTest {
    @Test fun idleLeavesAllPagesInTheirNativePositions() {
        for (page in -2..2) {
            assertEquals(ImageRevealTransform(), imageRevealTransform(page, 0f))
        }
    }

    @Test fun outgoingShrinksAndIncomingSlidesUnderInEitherDirection() {
        val right = imageRevealTransform(1, 0.4f)
        val left = imageRevealTransform(-1, -0.4f)
        assertEquals(0.936f, imageRevealTransform(0, 0.4f).scale, 0.0001f)
        assertEquals(imageRevealTransform(0, 0.4f), imageRevealTransform(0, -0.4f))
        assertEquals(1f, right.scale, 0f)
        assertTrue(right.shiftInWidths < 0f)
        assertEquals(-right.shiftInWidths, left.shiftInWidths, 0.0001f)
        assertEquals(ImageRevealTransform(), imageRevealTransform(-1, 0.4f))
        assertEquals(ImageRevealTransform(), imageRevealTransform(2, 0.4f))
    }

    @Test fun fullSwipeLandsOnTheNativePositionAndReversalReturnsToRest() {
        assertEquals(0f, imageRevealTransform(1, 1f).shiftInWidths, 0f)
        assertEquals(0f, imageRevealTransform(-1, -1f).shiftInWidths, 0.0001f)
        assertTrue(imageRevealTransform(1, 0.001f).shiftInWidths > -0.005f)
        assertEquals(ImageRevealTransform(), imageRevealTransform(1, 0f))
        assertEquals(0.84f, imageRevealTransform(0, 1.1f).scale, 0.0001f)
    }
}
