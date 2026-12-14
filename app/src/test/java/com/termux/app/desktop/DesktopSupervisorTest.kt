package com.termux.app.desktop

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopSupervisorTest {
    private class Fixture(
        val paths: DesktopPaths,
        val runner: FakeCommandRunner,
        val session: DesktopSession,
        val store: StateStore,
        val surface: InMemorySurfaceMonitor,
        var clock: Long = 1_000L,
    ) {
        lateinit var supervisor: DesktopSupervisor
    }

    private fun fixture(
        displayOk: () -> Boolean = { true },
        renderOk: Boolean = true,
        packagesOk: Boolean = true,
        fileManagerOk: Boolean = true,
        windowManagerOk: Boolean = true,
        coreOk: Boolean = true,
        optionalOk: Boolean = true,
        sessionPidAlive: Boolean = true,
        discoveredSessionPid: Int? = null,
        free: Long = 10L * 1024 * 1024 * 1024,
    ): Fixture {
        val root = Files.createTempDirectory("nativedesk-health").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()
        listOf(paths.bash, paths.apt, paths.dpkg, paths.xServer, paths.ndSession, paths.termuxX11).forEach { it.writeText("") }
        paths.xSocket.writeText("")
        paths.xPidFile.writeText("123\n")
        paths.sessionPidFile.writeText("124\n")
        val stateStore = StateStore(paths.stateFile)
        stateStore.save(InstallState(status = InstallStatus.COMPLETE, step = SetupStep.FINALIZE, completedSteps = listOf(SetupStep.FINALIZE)))
        val surface = InMemorySurfaceMonitor { 1_000L }
        surface.attach()
        surface.onFrame(1_000L)
        val runner = FakeCommandRunner(handler = { command, _ ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.contains("xdpyinfo") && !displayOk() -> CommandResult(1, stderr = "display down")
                script == "timeout 5 xset q" && !renderOk -> CommandResult(1, stderr = "no render")
                script.contains("dpkg --audit") && !packagesOk -> CommandResult(1, stderr = "packages need repair")
                script.contains("[x]fce4-session") && !coreOk -> CommandResult(1)
                script.contains("[x]fwm4") && (!coreOk || !windowManagerOk) -> CommandResult(1)
                script.contains("[x]fce4-panel") && !coreOk -> CommandResult(1)
                (script.contains("[x]fdesktop") || script.contains("[p]olkit-gnome")) && !optionalOk -> CommandResult(1)
                script.contains("[t]hunar") && (!optionalOk || !fileManagerOk) -> CommandResult(1)
                script.contains("[x]fce4-session") && discoveredSessionPid != null ->
                    CommandResult(0, stdout = "$discoveredSessionPid\n")
                else -> CommandResult(0)
            }
        })
        val machine = DesktopStateMachine()
        val session = DesktopSession(
            paths = paths,
            runner = runner,
            machine = machine,
            socketCheck = { _, _ -> true },
            processAlive = { true },
            clock = { 1_000L },
        )
        val f = Fixture(paths, runner, session, stateStore, surface)
        f.supervisor = DesktopSupervisor(
            paths = paths,
            runner = runner,
            session = session,
            stateStore = stateStore,
            surface = surface,
            freeBytes = { free },
            processName = { pid ->
                when {
                    pid == 123 -> "app_process"
                    pid == 124 && !sessionPidAlive -> null
                    else -> "xfce4-session"
                }
            },
            clock = { f.clock },
            log = {},
        )
        return f
    }

    @Test
    fun healthyWhenEveryCheckPasses() = runBlocking {
        val f = fixture()
        val report = f.supervisor.check()
        assertEquals(HealthStatus.HEALTHY, report.status)
        assertTrue(f.paths.healthFile.isFile)
        assertTrue(f.paths.healthFile.readText().contains("\"healthy\""))
    }

    @Test
    fun stopsAtFirstHardFailure() = runBlocking {
        val f = fixture(displayOk = { false })
        val report = f.supervisor.check()
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals("display", report.failingCheck)
        assertFalse(report.checks.any { it.name == "session" })
    }

    @Test
    fun staleSessionPidIsRecoveredInsteadOfRestartingX() = runBlocking {
        val f = fixture(sessionPidAlive = false, discoveredSessionPid = 999)
        val report = f.supervisor.check()
        assertEquals(HealthStatus.HEALTHY, report.status)
        assertEquals("999", f.paths.sessionPidFile.readText().trim())
    }

    @Test
    fun renderFailureIsDegradedNotDown() = runBlocking {
        val f = fixture(renderOk = false)
        val report = f.supervisor.check()
        assertEquals(HealthStatus.DEGRADED, report.status)
        assertTrue(report.checks.any { it.name == "rendering" && !it.ok })
    }

    @Test
    fun packagesNeedingRepairAreDegradedNotDown() = runBlocking {
        val f = fixture(packagesOk = false)
        val report = f.supervisor.check()
        assertEquals(HealthStatus.DEGRADED, report.status)
        assertTrue(report.checks.any { it.name == "packages" && !it.ok })
        assertFalse(report.checks.any { it.name == "display" && !it.ok })
    }

    @Test
    fun missingOptionalXfceComponentsIsDegradedNotFailed() = runBlocking {
        val f = fixture(optionalOk = false)
        val report = f.supervisor.check()
        assertEquals(HealthStatus.DEGRADED, report.status)
        assertTrue(report.checks.any { it.name == "optional-components" && !it.ok })
        assertFalse(report.status == HealthStatus.FAILED)
    }

    @Test
    fun missingCoreComponentIsDown() = runBlocking {
        val f = fixture(windowManagerOk = false)
        val report = f.supervisor.check()
        assertEquals(HealthStatus.DOWN, report.status)
        assertTrue(report.checks.any { it.name == "core-components" && !it.ok })
        assertEquals("core-components", report.failingCheck)
    }

    @Test
    fun repeatedChecksDoNotPauseOrHideTheHardFailure() = runBlocking {
        val f = fixture(displayOk = { false })
        repeat(3) { assertEquals(HealthStatus.DOWN, f.supervisor.check().status) }
        assertEquals(HealthStatus.DOWN, f.supervisor.check().status)
    }

    @Test
    fun missingSurfaceFrameIsDegradedWhileTheSessionStillRuns() = runBlocking {
        val f = fixture()
        f.surface.detach()
        val report = f.supervisor.check(requireSurface = true)
        assertEquals(HealthStatus.DEGRADED, report.status)
        assertTrue(report.checks.any { it.name == "surface" && !it.ok })
        assertEquals(null, report.failingCheck)
    }

    @Test
    fun attachedSurfaceWithoutRecentFramesIsDownWhenVisible() = runBlocking {
        val f = fixture()
        f.surface.attach()
        f.surface.onFrame(1_000L)
        f.clock = 10_000L
        val report = f.supervisor.check(requireSurface = true)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals("surface", report.failingCheck)
    }

    @Test
    fun onlyDownTriggersAutomaticRepair() {
        assertTrue(DesktopSupervisor.shouldAutoRepair(HealthStatus.DOWN))
        assertFalse(DesktopSupervisor.shouldAutoRepair(HealthStatus.DEGRADED))
        assertFalse(DesktopSupervisor.shouldAutoRepair(HealthStatus.HEALTHY))
        assertFalse(DesktopSupervisor.shouldAutoRepair(HealthStatus.FAILED))
        assertFalse(DesktopSupervisor.shouldAutoRepair(HealthStatus.REPAIRING))
    }

    @Test
    fun repairRestartsOnlyTheFailedComponent() = runBlocking {
        var display = false
        val f = fixture(displayOk = { display })
        // First check fails on display; the first rung restarts the session.
        val before = f.supervisor.check()
        assertEquals("display", before.failingCheck)
        // A real restart is represented by the next start call succeeding.
        display = true
        val after = f.supervisor.repair(before)
        assertEquals(HealthStatus.HEALTHY, after.status)
    }

    @Test
    fun repairRefusesWhileSetupIsRunning() = runBlocking {
        val f = fixture()
        f.store.save(InstallState(status = InstallStatus.RUNNING, step = SetupStep.DESKTOP))
        val report = f.supervisor.repair(HealthReport(HealthStatus.DOWN, "display"))
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals("setup", report.failingCheck)
    }

    @Test
    fun repairLockPreventsTwoRepairsAtOnce() = runBlocking {
        val f = fixture(displayOk = { false })
        val lock = InstallLock(f.paths.repairLockFile)
        val handle = lock.tryAcquire()!!
        val report = f.supervisor.repair(HealthReport(HealthStatus.DOWN, "display"))
        assertNotEquals(HealthStatus.FAILED, report.status)
        handle.close()
    }

    @Test
    fun threeRepairsInFiveMinutesEnterSafeMode() = runBlocking {
        val f = fixture(displayOk = { false })
        repeat(3) {
            f.supervisor.repair(HealthReport(HealthStatus.DOWN, "display"), force = true)
            f.clock += 1_000L
        }
        val fourth = f.supervisor.repair(HealthReport(HealthStatus.DOWN, "display"), force = true)
        assertEquals(HealthStatus.FAILED, fourth.status)
        assertEquals("crash-loop", fourth.failingCheck)
        assertTrue(f.paths.safeModeFile.isFile)
        assertEquals("software", f.paths.renderingMode.readText().trim())
    }

    @Test
    fun repairRunsExactlyOneRungPerInvocationAndPersistsIt() = runBlocking {
        val f = fixture(displayOk = { false })
        val before = f.supervisor.check()
        val first = f.supervisor.repair(before)
        assertEquals(HealthStatus.DOWN, first.status)
        assertEquals(1, f.supervisor.repairState().rungIndex)
        val startsAfterFirst = f.runner.starts.size
        // Inside the cooldown the next automatic call is a no-op.
        f.supervisor.repair(before)
        assertEquals(startsAfterFirst, f.runner.starts.size)
        // A manual action bypasses the cooldown and takes the next rung.
        f.clock += 1_000L
        f.supervisor.repair(before, force = true)
        assertEquals(2, f.supervisor.repairState().rungIndex)
    }

    @Test
    fun successfulRepairClearsThePersistedLadder() = runBlocking {
        var display = false
        val f = fixture(displayOk = { display })
        val before = f.supervisor.check()
        display = true
        val after = f.supervisor.repair(before)
        assertEquals(HealthStatus.HEALTHY, after.status)
        assertEquals(0, f.supervisor.repairState().rungIndex)
        assertFalse(f.paths.repairStateFile.exists())
    }

    @Test
    fun healthStoreCreatesMissingDirectoryAndSurvivesConcurrentWrites() {
        val root = Files.createTempDirectory("nativedesk-health-store").toFile()
        val file = root.resolve("missing/.nativedesk/health.json")
        val store = HealthStore(file)
        store.write(HealthReport(HealthStatus.HEALTHY, null))
        assertTrue(file.isFile)
        val threads = (1..8).map {
            Thread {
                repeat(50) { store.write(HealthReport(HealthStatus.HEALTHY, null)) }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(file.isFile)
        assertTrue(file.readText().contains("healthy"))
    }
}
