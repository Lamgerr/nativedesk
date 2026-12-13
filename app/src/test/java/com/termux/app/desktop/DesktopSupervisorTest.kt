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
        val starter: DesktopStarter? = null,
    )

    private fun fixture(
        complete: Boolean = true,
        healthy: Boolean = true,
        free: Long = 10L * 1024 * 1024 * 1024,
        starterFactory: ((DesktopPaths) -> DesktopStarter)? = null,
        probeFactory: ((DesktopPaths) -> DisplayProbe)? = null,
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
                script.contains("rm -f") && script.contains("X11-unix") -> {
                    paths.xSocket.delete()
                    paths.xLock.delete()
                    paths.xPidFile.delete()
                    CommandResult(1)
                }
                script.contains("ps -p") -> CommandResult(0, stdout = "termux-x11\n")
                else -> CommandResult(0)
            }
        }
        val monitor = InMemorySurfaceMonitor()
        if (healthy) {
            monitor.attach()
            monitor.onFrame(now)
        }
        val probe = probeFactory?.invoke(paths) ?: SocketFileDisplayProbe(paths.xSocket)
        val checker = DesktopHealthChecker(
            paths = paths,
            runner = runner,
            stateStore = state,
            surfaceMonitor = monitor,
            displayProbe = probe,
            clock = { now },
            freeBytes = { free },
            softwareRendering = { false },
            sessionBinary = { "xfce4-session" },
        )
        val software = SoftwareRenderingStore(paths.renderingMode)
        val actualStarter = starterFactory?.invoke(paths) ?: NoopDesktopStarter
        val ladder = RepairLadder(paths, runner, software)
        val supervisor = DesktopSupervisor(
            paths = paths,
            stateStore = state,
            checker = checker,
            ladder = ladder,
            healthStore = HealthStore(paths.healthFile),
            installLock = InstallLock(paths.installLockFile),
            runner = runner,
            starter = actualStarter,
            displayProbe = probe,
            softwareRendering = software,
            clock = { now },
            sleep = { now += it },
            log = {},
        )
        return Fixture(paths, state, runner, supervisor, actualStarter)
    }

    @Test
    fun staleSocketWithoutAConnectionRestartsX() {
        val f = fixture(
            healthy = true,
            starterFactory = { FakeDesktopStarter(it) },
            probeFactory = { FakeDisplayProbe(mutableListOf(false, false), fallback = true) },
        )
        val result = f.supervisor.ensureRunning(requireSurface = false, allowStart = true)
        assertEquals(HealthStatus.HEALTHY, result.status)
        assertEquals(1, (f.starter as FakeDesktopStarter).xStarts)
    }

    @Test
    fun exitedDisplayIsReportedInsteadOfWaiting() {
        val f = fixture(
            healthy = false,
            starterFactory = { FakeDesktopStarter(it, xExitCode = 1) },
            probeFactory = { FakeDisplayProbe() },
        )
        assertFalse(f.supervisor.startDesktopComponents())
        assertEquals(HealthStatus.DOWN, f.supervisor.state.value.status)
        assertTrue(f.supervisor.state.value.message.contains("stopped (code 1)"))
        assertEquals(0, (f.starter as FakeDesktopStarter).sessionStarts)
    }

    @Test
    fun exitedSessionIsReportedInsteadOfWaiting() {
        val f = fixture(
            healthy = true,
            starterFactory = { FakeDesktopStarter(it, sessionExitCode = 2) },
            probeFactory = { FakeDisplayProbe(fallback = true) },
        )
        assertFalse(f.supervisor.startDesktopComponents())
        assertEquals(HealthStatus.DOWN, f.supervisor.state.value.status)
        assertTrue(f.supervisor.state.value.message.contains("stopped (code 2)"))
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

    @Test
    fun explicitStartStartsXThenSessionAndRepeatedCallsJoinIt() {
        lateinit var starter: FakeDesktopStarter
        val f = fixture(healthy = false, starterFactory = {
            FakeDesktopStarter(it).also { created -> starter = created }
        })
        val beforeThreads = Thread.activeCount()

        val first = f.supervisor.ensureRunning(requireSurface = false, allowStart = true)
        repeat(99) { f.supervisor.ensureRunning(requireSurface = false, allowStart = true) }

        assertEquals(HealthStatus.HEALTHY, first.status)
        assertEquals(1, starter.xStarts)
        assertEquals(1, starter.sessionStarts)
        assertTrue(Thread.activeCount() <= beforeThreads + 2)
    }

    @Test
    fun aFailedXStartIsReportedWithTheLogTail() {
        lateinit var starter: FakeDesktopStarter
        val f = fixture(healthy = false, starterFactory = {
            FakeDesktopStarter(it, failX = true).also { created -> starter = created }
        })
        f.paths.x11Log.writeText("termux-x11: cannot open display :0\n")

        val state = f.supervisor.ensureRunning(requireSurface = false, allowStart = true)

        assertEquals(HealthStatus.DOWN, state.status)
        assertTrue(state.message.contains("display could not be started"))
        assertEquals(1, starter.xStarts)
    }

    @Test
    fun staleSocketAndLockAreRemovedBeforeStarting() {
        lateinit var starter: FakeDesktopStarter
        val f = fixture(healthy = false, starterFactory = {
            FakeDesktopStarter(it).also { created -> starter = created }
        })
        f.paths.xSocket.writeText("")
        f.paths.xLock.writeText("999")
        f.paths.xPidFile.delete()

        val state = f.supervisor.ensureRunning(requireSurface = false, allowStart = true)

        assertEquals(HealthStatus.HEALTHY, state.status)
        assertEquals(1, starter.xStarts)
        assertTrue(f.runner.scripts().any { it.contains("rm -f") && it.contains("X11-unix") })
    }

    @Test
    fun checksNeverStartTheDesktopWithoutAnExplicitAllowStart() {
        lateinit var starter: FakeDesktopStarter
        val f = fixture(healthy = false, starterFactory = {
            FakeDesktopStarter(it).also { created -> starter = created }
        })

        val state = f.supervisor.ensureRunning(requireSurface = false, allowStart = false)

        assertEquals(HealthStatus.DOWN, state.status)
        assertEquals(0, starter.xStarts)
        assertEquals(0, starter.sessionStarts)
    }
}
