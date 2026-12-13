package com.termux.app

import com.termux.x11.input.TrackpadMotionAccumulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TrackpadMotionTest {
    @Test
    fun carriesSubPixelMotionBetweenEvents() {
        val accumulator = TrackpadMotionAccumulator()
        repeat(9) {
            accumulator.add(0.1f, 0f)
            assertFalse(accumulator.hasMotion())
        }
        accumulator.add(0.1f, 0f)
        assertTrue(accumulator.hasMotion())
        assertEquals(1f, accumulator.x, 0f)
        assertEquals(0f, accumulator.y, 0f)
    }

    @Test
    fun neverLosesMotionInEitherDirection() {
        val accumulator = TrackpadMotionAccumulator()
        var total = 0f
        repeat(100) {
            accumulator.add(-0.25f, 0.3f)
            total += accumulator.x
        }
        assertEquals(-25f, total, 0f)
    }

    @Test
    fun resetDropsOnlyThePendingFraction() {
        val accumulator = TrackpadMotionAccumulator()
        accumulator.add(0.6f, 0f)
        accumulator.reset()
        assertFalse(accumulator.hasMotion())
        accumulator.add(0.4f, 0f)
        assertFalse(accumulator.hasMotion())
    }

    @Test
    fun relativeMouseEventsDoNotUseX11Acceleration() {
        val source = listOf(
            File("lorie/src/main/cpp/lorie/cmdentrypoint.cpp"),
            File("../lorie/src/main/cpp/lorie/cmdentrypoint.cpp"),
        ).first { it.isFile }.readText()
        assertFalse(source.contains("POINTER_RELATIVE | POINTER_ACCELERATE"))
        assertTrue(source.contains("flags = (e.mouse.relative) ? POINTER_RELATIVE :"))
    }
}
