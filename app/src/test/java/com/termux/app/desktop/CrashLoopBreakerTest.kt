package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLoopBreakerTest {
    private var now = 1_000_000L
    private val breaker = CrashLoopBreaker(clock = { now })

    @Test
    fun threeRepairsInFiveMinutesEnterSafeMode() {
        repeat(3) {
            assertTrue(breaker.canRepair())
            breaker.recordRepair()
            breaker.recordFailure()
            now += 60_000L
        }
        assertTrue(breaker.isSafeMode)
        assertFalse(breaker.canRepair())
    }

    @Test
    fun successClearsSafeModeAndBackoff() {
        repeat(3) { breaker.recordRepair() }
        assertTrue(breaker.isSafeMode)
        breaker.recordSuccess()
        assertFalse(breaker.isSafeMode)
        assertEquals(0, breaker.repairAttempts)
        assertTrue(breaker.canRepair())
    }

    @Test
    fun failureBacksOffExponentially() {
        breaker.recordFailure()
        assertEquals(30_000L, breaker.nextAllowedAt() - now)
        now += 30_000L
        assertTrue(breaker.canRepair())
        breaker.recordFailure()
        assertEquals(60_000L, breaker.nextAllowedAt() - now)
    }

    @Test
    fun repairWindowDropsOldAttempts() {
        repeat(2) {
            breaker.recordRepair()
            now += 6 * 60_000L
        }
        breaker.recordRepair()
        assertFalse(breaker.isSafeMode)
    }
}
