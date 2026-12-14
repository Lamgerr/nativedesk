package com.termux.app

import com.termux.x11.input.TrackpadMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadMotionTest {
    @Test
    fun gainIsMonotonicInVelocity() {
        var previous = TrackpadMotion.gainFor(0f, 100)
        for (velocity in listOf(0.1f, 0.5f, 1f, 2f, 4f, 8f)) {
            val current = TrackpadMotion.gainFor(velocity, 100)
            assertTrue("gain must not decrease at velocity $velocity", current >= previous)
            previous = current
        }
    }

    @Test
    fun gainIsClampedAtBothEnds() {
        assertEquals(0.4f, TrackpadMotion.gainFor(0f, 100), 0.0001f)
        assertEquals(3.5f, TrackpadMotion.gainFor(100f, 100), 0.0001f)
        assertEquals(0.2f, TrackpadMotion.gainFor(0f, 50), 0.0001f)
        assertEquals(7f, TrackpadMotion.gainFor(100f, 200), 0.0001f)
    }

    @Test
    fun remainderIsConserved() {
        val motion = TrackpadMotion()
        val dx = 1.7f
        val dy = 0.3f
        val velocity = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat() / 16f
        val gain = TrackpadMotion.gainFor(0.5f * velocity, 100)
        val output = motion.apply(dx, dy, 16L, 100)
        assertEquals(dx * gain, output[0] + motion.remainderX(), 0.0001f)
        assertEquals(dy * gain, output[1] + motion.remainderY(), 0.0001f)
    }

    @Test
    fun resetDropsRemainderAndVelocity() {
        val motion = TrackpadMotion()
        motion.apply(1.3f, 1.3f, 16L, 140)
        assertTrue(motion.remainderX() != 0f || motion.remainderY() != 0f)
        motion.reset()
        assertEquals(0f, motion.remainderX(), 0f)
        assertEquals(0f, motion.remainderY(), 0f)
    }

    @Test
    fun speedPreferenceScalesTheOutput() {
        val slow = TrackpadMotion()
        val fast = TrackpadMotion()
        val slowOut = slow.apply(2f, 0f, 16L, 100)
        val fastOut = fast.apply(2f, 0f, 16L, 200)
        assertEquals((slowOut[0] + slow.remainderX()) * 2f, fastOut[0] + fast.remainderX(), 0.001f)
    }
}
