package com.termux.app.desktop

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopSessionTest {
    private data class Fixture(
        val paths: DesktopPaths,
        val runner: FakeCommandRunner,
        val machine: DesktopStateMachine,
        val session: DesktopSession,
    )

    private fun fixture(
        processAlive: (Int) -> Boolean = { true },
        socketCheck: (java.io.File, Long) -> Boolean = { _, _ -> true },
        ensureLoader: () -> Boolean = { true },
        handler: (List<String>, Map<String, String>) -> CommandResult = { _, _ -> CommandResult(0) },
    ): Fixture {
        val root = Files.createTempDirectory("nativedesk-session").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()
        paths.ndSession.writeText("#!/bin/sh\n")
        val runner = FakeCommandRunner(handler)
        val machine = DesktopStateMachine()
        val session = DesktopSession(
            paths = paths,
            runner = runner,
            machine = machine,
            socketCheck = socketCheck,
            processAlive = processAlive,
            clock = { 1_000L },
            ensureLoader = ensureLoader,
        )
        return Fixture(paths, runner, machine, session)
    }

    private fun markRunning(f: Fixture) {
        f.paths.xSocket.writeText("")
        f.paths.sessionPidFile.writeText("123\n")
    }

    @Test
    fun ensureRunningStartsOnceAndIsIdempotent() = runBlocking {
        val f = fixture()
        assertEquals(DesktopPhase.RUNNING, f.session.ensureRunning().status)
        markRunning(f)
        assertEquals(DesktopPhase.RUNNING, f.session.ensureRunning().status)
        assertEquals(1, f.runner.calls.count { it.command.getOrNull(1) == "start" })
    }

    @Test
    fun ensureRunningWithoutPermissionNeverStarts() = runBlocking {
        val f = fixture()
        assertEquals(DesktopPhase.STOPPED, f.session.ensureRunning(allowStart = false).status)
        assertTrue(f.runner.calls.none { it.command.getOrNull(1) == "start" })
    }

    @Test
    fun startFailureNamesTheFailingCheck() = runBlocking {
        val f = fixture { _, _ -> CommandResult(1, stderr = "boom") }
        val state = f.session.ensureRunning()
        assertEquals(DesktopPhase.FAILED, state.status)
        assertEquals("session", state.failingCheck)
    }

    @Test
    fun loaderFailureStopsBeforeStartingTheSession() = runBlocking {
        val f = fixture(ensureLoader = { false })
        val state = f.session.ensureRunning()
        assertEquals(DesktopPhase.FAILED, state.status)
        assertEquals("loader", state.failingCheck)
        assertTrue(f.runner.calls.none { it.command.getOrNull(1) == "start" })
    }

    @Test
    fun restartOnceStopsAndStarts() = runBlocking {
        val f = fixture()
        f.session.restartOnce()
        assertEquals(listOf("stop", "start"), f.runner.calls.map { it.command.getOrNull(1) })
    }

    @Test
    fun thermalFailurePausesWithoutChangingTheProcess() = runBlocking {
        val f = fixture()
        val state = f.session.onThermalStatus(4)
        assertEquals(DesktopPhase.FAILED, state.status)
        assertEquals("thermal", state.failingCheck)
        assertEquals(4, state.thermalStatus)
    }

    @Test
    fun frameCallbackRunsPostFrameOnlyOnce() {
        val f = fixture()
        f.session.onFrame()
        f.session.onFrame()
        assertEquals(1, f.runner.calls.count { it.command.getOrNull(1) == "post-frame" })
    }

    @Test
    fun postFrameRunsAgainAfterARestart() = runBlocking {
        val f = fixture()
        f.session.ensureRunning()
        f.session.onFrame()
        f.session.stop("test")
        f.session.ensureRunning()
        f.session.onFrame()
        assertEquals(2, f.runner.calls.count { it.command.getOrNull(1) == "post-frame" })
    }

    @Test
    fun missingSocketAndPidAreReportedWithoutStarting() {
        val f = fixture()
        assertEquals("The X server is not running.", f.session.check())
        f.paths.xSocket.writeText("")
        assertEquals("The desktop session pid is missing.", f.session.check())
        f.paths.sessionPidFile.writeText("not-a-pid")
        assertEquals("The desktop session pid is missing.", f.session.check())
    }

    @Test
    fun localSocketFailureFallsBackToTheXProtocolProbe() {
        val f = fixture(
            socketCheck = { _, _ -> false },
            handler = { command, _ ->
                if (command.lastOrNull()?.contains("xdpyinfo") == true) CommandResult(0)
                else CommandResult(1)
            },
        )
        f.paths.xSocket.writeText("")
        f.paths.bash.writeText("")
        f.paths.sessionPidFile.writeText("123\n")
        assertNull(f.session.check())
    }

    @Test
    fun ensureRunningDoesNotRestartWhenLocalSocketFailsButXAnswers() = runBlocking {
        val f = fixture(
            socketCheck = { _, _ -> false },
            handler = { command, _ ->
                if (command.lastOrNull()?.contains("xdpyinfo") == true) CommandResult(0)
                else CommandResult(0)
            },
        )
        f.paths.xSocket.writeText("")
        f.paths.bash.writeText("")
        f.paths.sessionPidFile.writeText("123\n")
        assertEquals(DesktopPhase.RUNNING, f.session.ensureRunning().status)
        assertEquals(0, f.runner.calls.count { it.command.getOrNull(1) == "start" })
    }

    @Test
    fun successfulStartIsNotStoppedByASecondaryProbeFailure() = runBlocking {
        val f = fixture(
            socketCheck = { _, _ -> false },
            handler = { command, _ ->
                if (command.getOrNull(1) == "start") CommandResult(0)
                else CommandResult(1)
            },
        )
        val state = f.session.ensureRunning()
        assertEquals(DesktopPhase.RUNNING, state.status)
        assertTrue(f.runner.calls.none { it.command.getOrNull(1) == "stop" })
    }

    @Test
    fun socketAndXProtocolFailureIsNotHealthy() {
        val f = fixture(
            socketCheck = { _, _ -> false },
            handler = { _, _ -> CommandResult(1) },
        )
        f.paths.xSocket.writeText("")
        f.paths.bash.writeText("")
        f.paths.sessionPidFile.writeText("123\n")
        assertEquals("The X server does not answer.", f.session.check())
    }

    @Test
    fun staleSessionPidIsRecoveredFromTheProcessList() {
        val f = fixture(
            handler = { command, _ ->
                if (command.lastOrNull()?.contains("pgrep -f '[x]fce4-session") == true)
                    CommandResult(0, stdout = "456\n")
                else CommandResult(0)
            },
            processAlive = { it == 456 },
        )
        f.paths.bash.writeText("")
        f.paths.xSocket.writeText("")
        f.paths.sessionPidFile.writeText("999\n")
        assertNull(f.session.check())
        assertEquals("456", f.paths.sessionPidFile.readText().trim())
    }

    @Test
    fun surfaceMonitorTracksAttachAndFrames() {
        var now = 1L
        val monitor = InMemorySurfaceMonitor { now }
        monitor.attach()
        assertTrue(monitor.isAttached())
        now = 5L
        monitor.onFrame(5L)
        assertEquals(5L, monitor.lastFrameAt())
        monitor.detach()
        assertNull(if (monitor.isAttached()) "attached" else null)
    }
}
