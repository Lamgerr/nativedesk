package com.termux.app

import com.termux.x11.LatencyTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LatencyTrackerTest {
    @Test
    fun reportsPercentilesForInputToFrame() {
        val base = 1_000_000_000L
        for (i in 1..100) {
            LatencyTracker.onInput(base)
            LatencyTracker.onFrameCommit(base + i * 1_000_000L)
        }
        val snapshot = LatencyTracker.snapshot()
        assertEquals(100, snapshot.frameSamples)
        assertEquals(50.0, snapshot.inputToFrameP50Ms, 0.001)
        assertEquals(95.0, snapshot.inputToFrameP95Ms, 0.001)
    }

    @Test
    fun separatesCursorAndFrameSamples() {
        val base = 2_000_000_000L
        LatencyTracker.onInput(base)
        LatencyTracker.onNativeCursor(base + 4_000_000L)
        LatencyTracker.onFrameCommit(base + 12_000_000L)
        val snapshot = LatencyTracker.snapshot()
        assertTrue(snapshot.cursorSamples >= 1)
        assertTrue(snapshot.frameSamples >= 1)
        assertEquals("software", snapshot.cursorPath())
    }
}
