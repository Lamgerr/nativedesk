package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopSupervisorTest {
    private var now = 1_000_000L

    private data class Fixture(
        val paths: DesktopPaths,
        val state: StateStore,
        val runner: FakeCommandRunner,
        val supervisor: DesktopSupervisor,
    )

    private fun fixture(
        complete: Boolean = true,
        healthy: Boolean = true,
        free: Long = 10L * 1024 * 1024 * 1024,
    ): Fixture {
        val root = Files.createTempDirectory("nativedesk-supervisor").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()
        paths.xSocket.parentFile.mkdirs()
        if (healthy) paths.xSocket.writeText("")
        paths.xPidFile.writeText("123\n")
        paths.bash.writeText("")
        paths.tx11start.writeText("")
        val state = StateStore(paths.stateFile)
        state.save(
            InstallState(
                status = if (complete) InstallStatus.COMPLETE else InstallStatus.IDLE,
                step = if (complete) SetupStep.FINALIZE else null,
                completedSteps = if (complete) SetupStep.entries else emptyList(),
            ),
        )
        val runner = FakeCommandRunner { command, _ ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.contains("glxinfo") -> CommandResult(0, stdout = "OpenGL renderer string: Adreno")
                script.contains("ps -p") -> CommandResult(0, stdout = "termux-x11\n")
                else -> CommandResult(0)
            }
        }
        val monitor = InMemorySurfaceMonitor()
        if (healthy) {
            monitor.attach()
            monitor.onFrame(now)
        }
        val checker = DesktopHealthChecker(
            paths = paths,
            runner = runner,
            stateStore = state,
            surfaceMonitor = monitor,
            clock = { now },
            freeBytes = { free },
            softwareRendering = { false },
            sessionBinary = { "xfce4-session" },
        )
        val software = SoftwareRenderingStore(paths.renderingMode)
        val ladder = RepairLadder(paths, runner, software)
        val supervisor = DesktopSupervisor(
            paths = paths,
            stateStore = state,
            checker = checker,
            ladder = ladder,
            healthStore = HealthStore(paths.healthFile),
            installLock = InstallLock(paths.installLockFile),
            softwareRendering = software,
            clock = { now },
            log = {},
        )
        return Fixture(paths, state, runner, supervisor)
    }

    @Test
    fun repeatedEnsureRunningIsIdempotentWhenHealthy() {
        val f = fixture()
        val first = f.supervisor.ensureRunning(requireSurface = false)
        val callsAfterFirst = f.runner.calls.size
        val second = f.supervisor.ensureRunning(requireSurface = false)
        assertEquals(HealthStatus.HEALTHY, first.status)
        assertEquals(HealthStatus.HEALTHY, second.status)
        assertEquals(callsAfterFirst, f.runner.calls.size)
        assertFalse(f.runner.scripts().any { it.contains("tx11start") })
    }

    @Test
    fun incompleteSetupNeverStartsTheDesktop() {
        val f = fixture(complete = false)
        val state = f.supervisor.repair()
        assertEquals(HealthStatus.DOWN, state.status)
        assertTrue(state.message.contains("Finish setup"))
        assertEquals(0, f.runner.calls.size)
    }

    @Test
    fun setupRunningBlocksRepair() {
        val f = fixture()
        f.state.save(InstallState(status = InstallStatus.RUNNING, step = SetupStep.BASE))
        val state = f.supervisor.repair()
        assertEquals(HealthStatus.REPAIRING, state.status)
        assertTrue(state.message.contains("Setup is running"))
        assertEquals(0, f.runner.calls.size)
    }

    @Test
    fun repairDoesNothingWhenTheDesktopIsHealthy() {
        val f = fixture()
        val report = f.supervisor.check(requireSurface = false)
        val state = f.supervisor.repair(report)
        assertEquals(HealthStatus.HEALTHY, state.status)
        assertTrue(f.runner.scripts().none { it.contains("tx11start") })
    }

    @Test
    fun threeRepairsInFiveMinutesEnterSafeMode() {
        val f = fixture(healthy = false)
        repeat(3) {
            now += 61_000L
            f.supervisor.repair()
        }
        assertTrue(f.supervisor.isSafeMode())
        assertTrue(f.paths.renderingMode.readText().contains("software"))
        val state = f.supervisor.state.value
        assertEquals(HealthStatus.FAILED, state.status)
        assertTrue(state.safeMode)
        assertTrue(state.message.contains("Safe mode"))
    }

    @Test
    fun userInitiatedFixLeavesSafeMode() {
        val f = fixture(healthy = false)
        repeat(3) {
            now += 61_000L
            f.supervisor.repair()
        }
        assertTrue(f.supervisor.isSafeMode())
        f.supervisor.repair(userInitiated = true)
        assertFalse(f.supervisor.isSafeMode())
    }

    @Test
    fun lowStorageWarnsWithoutStartingARepair() {
        val f = fixture(healthy = true, free = 200L * 1024 * 1024)
        val state = f.supervisor.ensureRunning(requireSurface = false)
        assertEquals(HealthStatus.DEGRADED, state.status)
        assertEquals(CheckId.PREFIX, state.report?.failingCheck)
        assertFalse(f.runner.scripts().any { it.contains("tx11start") })
    }

    @Test
    fun healthReportIsPersisted() {
        val f = fixture()
        f.supervisor.check(requireSurface = false)
        assertTrue(f.paths.healthFile.isFile)
        val saved = HealthStore(f.paths.healthFile).load()
        assertEquals(HealthStatus.HEALTHY, saved?.status)
    }
}
