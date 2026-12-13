package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.nio.file.Files

class DesktopHealthCheckerTest {
    private fun fixture(): Triple<DesktopPaths, StateStore, InMemorySurfaceMonitor> {
        val root = Files.createTempDirectory("nativedesk-health").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()
        paths.xSocket.parentFile.mkdirs()
        paths.xSocket.writeText("")
        paths.xPidFile.writeText("123\n")
        val stateStore = StateStore(paths.stateFile)
        stateStore.save(InstallState(status = InstallStatus.COMPLETE, step = SetupStep.FINALIZE, completedSteps = SetupStep.entries))
        return Triple(paths, stateStore, InMemorySurfaceMonitor())
    }

    private fun runner(glxExit: Int = 0): FakeCommandRunner = FakeCommandRunner { command, _ ->
        val script = command.lastOrNull().orEmpty()
        when {
            script.contains("command -v glxinfo") -> CommandResult(0)
            script.contains("glxinfo -B") -> CommandResult(glxExit, stdout = if (glxExit == 0) "OpenGL renderer string: Adreno" else "")
            script.contains("dpkg --audit") -> CommandResult(0)
            script.contains("ps -p") -> CommandResult(0, stdout = "termux-x11\n")
            else -> CommandResult(0)
        }
    }

    private fun checker(
        paths: DesktopPaths,
        stateStore: StateStore,
        monitor: InMemorySurfaceMonitor,
        runner: FakeCommandRunner,
        free: Long = 10L * 1024 * 1024 * 1024,
        probe: DisplayProbe = FakeDisplayProbe(fallback = true),
    ) = DesktopHealthChecker(
        paths = paths,
        runner = runner,
        stateStore = stateStore,
        surfaceMonitor = monitor,
        displayProbe = probe,
        freeBytes = { free },
        softwareRendering = { false },
        sessionBinary = { "xfce4-session" },
    )

    @Test
    fun healthyDesktop() {
        val (paths, state, monitor) = fixture()
        monitor.attach()
        monitor.onFrame(System.currentTimeMillis())
        val report = checker(paths, state, monitor, runner()).check(requireSurface = false)
        assertEquals(HealthStatus.HEALTHY, report.status)
        assertEquals(null, report.failingCheck)
    }

    @Test
    fun missingSocketIsDownOnDisplay() {
        val (paths, state, monitor) = fixture()
        paths.xSocket.delete()
        val report = checker(paths, state, monitor, runner()).check(requireSurface = false)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.DISPLAY, report.failingCheck)
    }

    @Test
    fun socketWithoutAConnectionIsDownOnDisplay() {
        val (paths, state, monitor) = fixture()
        val report = checker(paths, state, monitor, runner(), probe = FakeDisplayProbe(mutableListOf(false)))
            .check(requireSurface = false)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.DISPLAY, report.failingCheck)
    }

    @Test
    fun packagesAuditFailureIsDown() {
        val (paths, state, monitor) = fixture()
        val runner = FakeCommandRunner { command, _ ->
            val script = command.lastOrNull().orEmpty()
            if (script.contains("dpkg --audit")) CommandResult(1, stderr = "broken packages") else CommandResult(0, stdout = "termux-x11\n")
        }
        val report = checker(paths, state, monitor, runner).check(requireSurface = false)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.PACKAGES, report.failingCheck)
    }

    @Test
    fun missingSessionProcessIsDown() {
        val (paths, state, monitor) = fixture()
        val runner = FakeCommandRunner { command, _ ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.contains("pgrep -f '[d]bus-daemon'") -> CommandResult(1)
                script.contains("ps -p") -> CommandResult(0, stdout = "termux-x11\n")
                else -> CommandResult(0)
            }
        }
        val report = checker(paths, state, monitor, runner).check(requireSurface = false)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.SESSION, report.failingCheck)
    }

    @Test
    fun audioFailureIsDown() {
        val (paths, state, monitor) = fixture()
        val runner = FakeCommandRunner { command, _ ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.contains("pactl info") -> CommandResult(1)
                script.contains("ps -p") -> CommandResult(0, stdout = "termux-x11\n")
                else -> CommandResult(0)
            }
        }
        val report = checker(paths, state, monitor, runner).check(requireSurface = false)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.AUDIO_KEYRING, report.failingCheck)
    }

    @Test
    fun missingAudioPackageIsDown() {
        val (paths, state, monitor) = fixture()
        val runner = FakeCommandRunner { command, _ ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.contains("command -v pulseaudio") -> CommandResult(1)
                script.contains("ps -p") -> CommandResult(0, stdout = "termux-x11\n")
                else -> CommandResult(0)
            }
        }
        val report = checker(paths, state, monitor, runner).check(requireSurface = false)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.AUDIO_KEYRING, report.failingCheck)
    }

    @Test
    fun lockedKeyringIsDown() {
        val (paths, state, monitor) = fixture()
        val runner = FakeCommandRunner { command, _ ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.contains("org.freedesktop.secrets") -> CommandResult(1)
                script.contains("ps -p") -> CommandResult(0, stdout = "termux-x11\n")
                else -> CommandResult(0)
            }
        }
        val report = checker(paths, state, monitor, runner).check(requireSurface = false)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.AUDIO_KEYRING, report.failingCheck)
    }

    @Test
    fun missingGlxinfoIsNotADegradedDesktop() {
        val (paths, state, monitor) = fixture()
        monitor.attach()
        monitor.onFrame(System.currentTimeMillis())
        val runner = FakeCommandRunner { command, _ ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.contains("command -v glxinfo") -> CommandResult(1)
                script.contains("dpkg --audit") -> CommandResult(0)
                script.contains("ps -p") -> CommandResult(0, stdout = "termux-x11\n")
                else -> CommandResult(0)
            }
        }
        val report = checker(paths, state, monitor, runner).check(requireSurface = false)
        assertEquals(HealthStatus.HEALTHY, report.status)
        assertEquals(null, report.failingCheck)
    }

    @Test
    fun renderFailureIsDegradedNotDown() {
        val (paths, state, monitor) = fixture()
        monitor.attach()
        monitor.onFrame(System.currentTimeMillis())
        val report = checker(paths, state, monitor, runner(glxExit = 1)).check(requireSurface = false)
        assertEquals(HealthStatus.DEGRADED, report.status)
        assertEquals(CheckId.RENDERING, report.failingCheck)
    }

    @Test
    fun missingSurfaceIsDownWhenVisible() {
        val (paths, state, monitor) = fixture()
        val report = checker(paths, state, monitor, runner()).check(requireSurface = true)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.SURFACE, report.failingCheck)
        assertNotNull(report.failingCheck)
    }

    @Test
    fun lowStorageIsDegradedNotDown() {
        val (paths, state, monitor) = fixture()
        monitor.attach()
        monitor.onFrame(System.currentTimeMillis())
        val report = checker(paths, state, monitor, runner(), free = 200L * 1024 * 1024)
            .check(requireSurface = false)
        assertEquals(HealthStatus.DEGRADED, report.status)
        assertEquals(CheckId.PREFIX, report.failingCheck)
    }

    @Test
    fun incompleteSetupFailsPrefix() {
        val (paths, _, monitor) = fixture()
        val state = StateStore(paths.stateFile)
        state.save(InstallState(status = InstallStatus.RUNNING, step = SetupStep.BASE))
        val report = checker(paths, state, monitor, runner()).check(requireSurface = false)
        assertEquals(HealthStatus.DOWN, report.status)
        assertEquals(CheckId.PREFIX, report.failingCheck)
    }
}
