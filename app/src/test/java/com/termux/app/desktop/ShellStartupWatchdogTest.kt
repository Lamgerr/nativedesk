package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellStartupWatchdogTest {
    private var now = 0L
    private var slowReports = 0

    private fun watchdog(timeoutMs: Long = 4_000L) = ShellStartupWatchdog(
        timeoutMs = timeoutMs,
        now = { now },
        onSlow = { slowReports++ },
    )

    @Test
    fun silentShellReportsOnce() {
        val watchdog = watchdog()
        watchdog.start()
        now += 4_000
        assertTrue(watchdog.check())
        assertFalse(watchdog.check())
        assertEquals(1, slowReports)
    }

    @Test
    fun outputResetsTheTimer() {
        val watchdog = watchdog()
        watchdog.start()
        now += 3_000
        watchdog.onOutput()
        now += 2_000
        assertFalse(watchdog.check())
        now += 2_000
        assertTrue(watchdog.check())
    }

    @Test
    fun exitedShellIsNotReported() {
        val watchdog = watchdog()
        watchdog.start()
        watchdog.onExit()
        now += 10_000
        assertFalse(watchdog.check())
        assertEquals(0, slowReports)
    }

    @Test
    fun safeTerminalBypassesUserStartupFiles() {
        assertEquals("bash", SafeTerminal.SHELL_NAME)
        assertTrue(SafeTerminal.ARGUMENTS.contains("--norc"))
        assertTrue(SafeTerminal.ARGUMENTS.contains("--noprofile"))
    }
}
