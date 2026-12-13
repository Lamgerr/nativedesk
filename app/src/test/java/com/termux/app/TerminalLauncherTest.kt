package com.termux.app

import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.FakeCommandRunner
import com.termux.app.desktop.FakeRunningProcess
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TerminalLauncherTest {
    private fun paths(): DesktopPaths {
        val root = Files.createTempDirectory("nativedesk-launcher").toFile()
        return DesktopPaths(root, root.resolve("usr")).also { it.ensureDirectories() }
    }

    @Test
    fun liveKittyOpensTheDisplayAndReusesOneProcess() = runBlocking {
        val process = FakeRunningProcess(exits = false)
        val runner = FakeCommandRunner(startHandler = { _, _ -> process })
        val launcher = TerminalLauncher(paths(), runner)
        var ready = 0
        val first = launcher.open({ true }) { ready++ }
        val second = launcher.open({ true }) { ready++ }
        assertEquals(TerminalStrategy.KITTY, first.strategy)
        assertEquals(TerminalStrategy.KITTY, second.strategy)
        assertEquals(1, runner.starts.size)
        assertEquals(2, ready)
    }

    @Test
    fun kittyExitZeroMeansSingleInstanceAlreadyHandledIt() = runBlocking {
        val runner = FakeCommandRunner(startHandler = { _, _ -> FakeRunningProcess(exits = true, code = 0) })
        val launcher = TerminalLauncher(paths(), runner)
        var ready = 0
        val result = launcher.open({ true }) { ready++ }
        assertEquals(TerminalStrategy.KITTY, result.strategy)
        assertEquals(1, ready)
    }

    @Test
    fun kittyFailureFallsBackToNativeForThatRenderer() = runBlocking {
        val process = FakeRunningProcess(exits = true, code = 1, tail = "cannot open display")
        val runner = FakeCommandRunner(startHandler = { _, _ -> process })
        var renderer = "hardware"
        val launcher = TerminalLauncher(paths(), runner) { renderer }
        val first = launcher.open({ true }) {}
        assertEquals(TerminalStrategy.NATIVE, first.strategy)
        assertTrue(first.message.contains("built-in"))
        assertTrue(process.destroyed)
        val second = launcher.open({ true }) {}
        assertEquals(TerminalStrategy.NATIVE, second.strategy)
        assertEquals(1, runner.starts.size)
        renderer = "software"
        launcher.open({ true }) {}
        assertEquals(2, runner.starts.size)
    }

    @Test
    fun unavailableDesktopUsesTheNativeTerminalWithoutStartingKitty() = runBlocking {
        val runner = FakeCommandRunner()
        val launcher = TerminalLauncher(paths(), runner)
        val result = launcher.open({ false }) {}
        assertEquals(TerminalStrategy.NATIVE, result.strategy)
        assertTrue(runner.starts.isEmpty())
        assertFalse(result.message.isBlank())
    }

    @Test
    fun missingKittyBinaryFallsBackWithoutThrowing() = runBlocking {
        val runner = FakeCommandRunner(startHandler = { _, _ -> null })
        val result = TerminalLauncher(paths(), runner).open({ true }) {}
        assertEquals(TerminalStrategy.NATIVE, result.strategy)
    }
}
