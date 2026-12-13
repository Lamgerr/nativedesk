package com.termux.app.desktop

import java.util.concurrent.atomic.AtomicBoolean

/** Ensures at most one repair cycle can run at a time. */
class RepairGate {
    private val running = AtomicBoolean(false)

    fun tryEnter(): Boolean = running.compareAndSet(false, true)
    fun exit() {
        running.set(false)
    }

    val isRepairing: Boolean get() = running.get()
}

/**
 * Stops automatic repair after three cycles in five minutes, then applies
 * exponential backoff between later attempts.
 */
class CrashLoopBreaker(
    private val windowMs: Long = 5 * 60_000L,
    private val maxRepairsInWindow: Int = 3,
    private val baseBackoffMs: Long = 30_000L,
    private val maxBackoffMs: Long = 30 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val repairs = ArrayDeque<Long>()
    private var attempts = 0
    private var nextAllowedAt = 0L

    var isSafeMode: Boolean = false
        private set

    val repairAttempts: Int get() = attempts

    fun canRepair(): Boolean = !isSafeMode && clock() >= nextAllowedAt

    fun recordRepair() {
        val now = clock()
        repairs.addLast(now)
        while (repairs.isNotEmpty() && now - repairs.first() > windowMs) repairs.removeFirst()
        if (repairs.size >= maxRepairsInWindow) isSafeMode = true
    }

    fun recordSuccess() {
        repairs.clear()
        attempts = 0
        nextAllowedAt = 0L
        isSafeMode = false
    }

    fun recordFailure() {
        attempts++
        val shift = (attempts - 1).coerceIn(0, 20)
        val backoff = (baseBackoffMs shl shift).coerceAtMost(maxBackoffMs)
        nextAllowedAt = clock() + backoff
    }

    fun nextAllowedAt(): Long = nextAllowedAt

    fun reset() {
        repairs.clear()
        attempts = 0
        nextAllowedAt = 0L
        isSafeMode = false
    }
}
