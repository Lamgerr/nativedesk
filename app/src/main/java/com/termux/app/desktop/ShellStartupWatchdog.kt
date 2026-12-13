package com.termux.app.desktop

/**
 * Detects an interactive shell that is alive but has produced no output.
 * Pure time arithmetic so it can be tested without Android's Handler.
 */
class ShellStartupWatchdog(
    private val timeoutMs: Long = 4_000L,
    private val now: () -> Long = System::currentTimeMillis,
    private val onSlow: () -> Unit,
) {
    constructor(timeoutMs: Long, now: () -> Long, onSlow: Runnable) :
        this(timeoutMs, now, { onSlow.run() })

    private var lastOutputAt = 0L
    private var armed = false
    private var slowReported = false

    fun start() {
        lastOutputAt = now()
        armed = true
        slowReported = false
    }

    fun onOutput() {
        if (armed) lastOutputAt = now()
    }

    fun onExit() {
        armed = false
    }

    /** Returns true once, when the timeout has elapsed without output. */
    fun check(): Boolean {
        if (!armed || slowReported) return false
        if (now() - lastOutputAt < timeoutMs) return false
        slowReported = true
        onSlow()
        return true
    }

    fun cancel() {
        armed = false
    }
}
