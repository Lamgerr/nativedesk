package com.termux.app.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * The only code allowed to start, stop or repair desktop components.
 *
 * It is deliberately synchronous: the Android service calls it from a
 * background thread, and unit tests can drive it with a fake CommandRunner.
 */
private const val START_TIMEOUT_MS = 30_000L
private const val START_POLL_MS = 250L
private const val SOCKET_CONNECT_TIMEOUT_MS = 1_000L
private const val LOG_TAIL_LINES = 5
private val XKB_NOISE = Regex(
    "xkbcomp|could not resolve keysym|errors from xkbcomp",
    RegexOption.IGNORE_CASE,
)

class DesktopSupervisor(
    private val paths: DesktopPaths,
    private val stateStore: StateStore,
    private val checker: DesktopHealthChecker,
    private val ladder: RepairLadder,
    private val healthStore: HealthStore,
    private val installLock: InstallLock,
    private val runner: CommandRunner = ProcessCommandRunner(),
    private val starter: DesktopStarter = NoopDesktopStarter,
    private val displayProbe: DisplayProbe = UnixDisplayProbe(paths.xSocket.absolutePath),
    private val softwareRendering: SoftwareRenderingStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val breaker: CrashLoopBreaker = CrashLoopBreaker(clock = clock),
    private val gate: RepairGate = RepairGate(),
    private val log: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow(
        DesktopHealthState(
            status = HealthStatus.DOWN,
            message = "Desktop has not been checked yet.",
        ),
    )
    val state: StateFlow<DesktopHealthState> = _state.asStateFlow()

    @Volatile private var lastReport: HealthReport? = null
    @Volatile private var lastRequireSurface = false
    @Volatile var lastCheckAt: Long = 0L
        private set

    @Synchronized
    fun check(requireSurface: Boolean): HealthReport {
        lastRequireSurface = requireSurface
        val report = checker.check(requireSurface)
        lastReport = report
        lastCheckAt = clock()
        healthStore.save(report)
        log("health ${report.status.key}: " + report.checks.joinToString { "${it.id.key}=${it.status.key}" })
        publish(report, report.status)
        return report
    }

    /**
     * Fast path used on app open, Open desktop and onNewIntent. It only starts
     * components when [allowStart] is true; boot and periodic checks must not
     * turn into an implicit autostart. Synchronization makes concurrent calls
     * join the first call instead of starting a second server.
     */
    @Synchronized
    fun ensureRunning(requireSurface: Boolean, allowStart: Boolean = false): DesktopHealthState {
        val setup = stateStore.load()
        if (!setup.isComplete) {
            publish(null, HealthStatus.DOWN, "Finish setup before opening the desktop.")
            return _state.value
        }
        if (gate.isRepairing) return _state.value
        val current = _state.value
        if (current.status == HealthStatus.HEALTHY && !requireSurface && clock() - lastCheckAt < 2_000L) {
            return current
        }
        val report = check(requireSurface)
        if (report.status == HealthStatus.HEALTHY) {
            breaker.recordSuccess()
            paths.safeModeFile.delete()
            publish(report, HealthStatus.HEALTHY)
            return _state.value
        }
        if (report.status == HealthStatus.DEGRADED && report.failingCheck != CheckId.RENDERING) {
            publish(report, HealthStatus.DEGRADED)
            return _state.value
        }
        if (!allowStart) {
            publish(report, report.status)
            return _state.value
        }
        if (report.failingCheck == CheckId.DISPLAY ||
            report.failingCheck == CheckId.SESSION ||
            report.failingCheck == CheckId.SURFACE
        ) {
            publish(report, HealthStatus.REPAIRING, "Getting your desktop ready…")
            if (!startDesktopComponents()) return _state.value
            val after = check(requireSurface)
            lastReport = after
            lastCheckAt = clock()
            healthStore.save(after)
            if (after.status == HealthStatus.HEALTHY) {
                breaker.recordSuccess()
                paths.safeModeFile.delete()
                publish(after, HealthStatus.HEALTHY)
            } else if (after.status == HealthStatus.DEGRADED && after.failingCheck == CheckId.RENDERING) {
                // A renderer that started but cannot draw is repaired now, not
                // on the next user tap. This is what makes software fallback
                // deterministic after a GPU driver update.
                return repair(after)
            } else {
                publish(after, after.status)
            }
            return _state.value
        }
        return repair(report)
    }

    @Synchronized
    fun repair(report: HealthReport? = lastReport, userInitiated: Boolean = false): DesktopHealthState {
        if (userInitiated) breaker.reset()
        if (report?.status == HealthStatus.HEALTHY) {
            breaker.recordSuccess()
            publish(report, HealthStatus.HEALTHY)
            return _state.value
        }
        val setupState = stateStore.load()
        if (setupState.status == InstallStatus.RUNNING || installLock.isHeld()) {
            publish(report ?: lastReport, HealthStatus.REPAIRING, "Setup is running; repair will wait.")
            return _state.value
        }
        if (!setupState.isComplete) {
            publish(report ?: lastReport, HealthStatus.DOWN, "Finish setup before opening the desktop.")
            return _state.value
        }
        if (gate.isRepairing) {
            log("repair already running")
            return _state.value
        }
        if (breaker.isSafeMode) {
            enterSafeMode(report ?: lastReport)
            return _state.value
        }
        if (!breaker.canRepair()) {
            publish(report ?: lastReport, HealthStatus.FAILED, "Waiting before the next automatic repair.")
            return _state.value
        }
        if (!gate.tryEnter()) return _state.value

        try {
            breaker.recordRepair()
            if (breaker.isSafeMode) {
                enterSafeMode(report ?: lastReport)
                return _state.value
            }
            publish(report ?: lastReport, HealthStatus.REPAIRING, "Getting your desktop ready…")
            var current = report ?: check(lastRequireSurface)
            for (rung in RepairRung.entries) {
                if (rung == RepairRung.FAILED || current.status == HealthStatus.HEALTHY) break
                if (current.failingCheck == CheckId.RENDERING &&
                    rung in setOf(RepairRung.COMPONENT, RepairRung.SESSION, RepairRung.HARD_RESET)) {
                    continue
                }
                ladder.execute(rung, current.failingCheck)
                val after = checker.check(lastRequireSurface)
                lastReport = after
                lastCheckAt = clock()
                healthStore.save(after)
                if (after.status == HealthStatus.HEALTHY) {
                    breaker.recordSuccess()
                    paths.safeModeFile.delete()
                    publish(after, HealthStatus.HEALTHY)
                    return _state.value
                }
                current = after
            }
            breaker.recordFailure()
            publish(current, HealthStatus.FAILED, failureMessage(current))
            return _state.value
        } finally {
            gate.exit()
        }
    }

    internal fun startDesktopComponents(): Boolean {
        cleanupStaleDisplay()
        if (!displayProbe.canConnect(SOCKET_CONNECT_TIMEOUT_MS)) {
            paths.x11Exit.delete()
            publish(lastReport, HealthStatus.REPAIRING, "Starting display…")
            if (!starter.startXServer()) {
                return failStart("The display could not be started. Open the log for details.")
            }
            if (!waitForDisplay()) return false
        }
        if (!sessionReady()) {
            paths.sessionExit.delete()
            publish(lastReport, HealthStatus.REPAIRING, "Starting desktop…")
            if (!starter.startDesktopSession()) {
                return failStart("The desktop session could not be started. Open the log for details.")
            }
            if (!waitForSession()) return false
            // The session writes its pid before the window manager and panel
            // finish starting. Give the checker a bounded window so the
            // display does not attach to a half-started desktop.
            val deadline = clock() + START_TIMEOUT_MS
            while (clock() < deadline) {
                val report = checker.check(false)
                if (report.status == HealthStatus.HEALTHY || report.status == HealthStatus.DEGRADED) break
                sleep(START_POLL_MS)
            }
        }
        return true
    }

    private fun cleanupStaleDisplay() {
        val script = buildString {
            append("pidfile=").append(quote(paths.xPidFile.absolutePath)).append("; ")
            append("if [ -S ").append(quote(paths.xSocket.absolutePath)).append(" ]; then ")
            append("if command -v xdpyinfo >/dev/null 2>&1 && xdpyinfo -display ")
            append(quote(paths.display)).append(" >/dev/null 2>&1; then exit 0; fi; ")
            append("if [ -f \"${'$'}pidfile\" ]; then pid=${'$'}(cat \"${'$'}pidfile\" 2>/dev/null); ")
            append("if [ -n \"${'$'}pid\" ] && kill -0 \"${'$'}pid\" 2>/dev/null && ")
            append("ps -p \"${'$'}pid\" -o comm= 2>/dev/null | grep -Eq 'termux-x11|Xwayland|Xlorie|Loader'; then exit 0; fi; fi; ")
            append("if ps -A -o ARGS 2>/dev/null | grep -Eq '[t]ermux-x11|[X]wayland|[X]lorie|[L]oader'; then exit 0; fi; ")
            append("fi; ")
            append("rm -f ").append(quote(paths.xSocket.absolutePath)).append(' ')
            append(quote(paths.xLock.absolutePath)).append(' ')
            append(quote(paths.xPidFile.absolutePath)).append(' ')
            append(quote("/tmp/.X${NATIVEDESK_DISPLAY_NUMBER}-lock")).append(' ')
            append(quote("/tmp/.X11-unix/X$NATIVEDESK_DISPLAY_NUMBER")).append(" 2>/dev/null || true")
        }
        runShell(script, 5_000)
    }

    private fun waitForDisplay(): Boolean {
        val deadline = clock() + START_TIMEOUT_MS
        while (clock() < deadline) {
            if (displayProbe.canConnect(SOCKET_CONNECT_TIMEOUT_MS)) return true
            val exitCode = readExitCode(paths.x11Exit)
            if (exitCode != null) {
                return failStart(stoppedMessage("Display", exitCode, paths.x11Log))
            }
            sleep(START_POLL_MS)
        }
        return failStart("The display did not start within 30 seconds." + tailSuffix(paths.x11Log))
    }

    private fun sessionReady(): Boolean {
        val pid = readPid(paths.desktopPidFile) ?: return false
        return runShell("kill -0 $pid 2>/dev/null", 3_000).succeeded
    }

    private fun waitForSession(): Boolean {
        val deadline = clock() + START_TIMEOUT_MS
        while (clock() < deadline) {
            if (sessionReady()) return true
            val exitCode = readExitCode(paths.sessionExit)
            if (exitCode != null) {
                return failStart(stoppedMessage("Desktop", exitCode, paths.sessionLog))
            }
            sleep(START_POLL_MS)
        }
        return failStart("The desktop session did not start within 30 seconds." + tailSuffix(paths.sessionLog))
    }

    private fun failStart(message: String): Boolean {
        log(message)
        publish(lastReport, HealthStatus.DOWN, message)
        return false
    }

    private fun runShell(script: String, timeoutMs: Long): CommandResult {
        val shell = if (paths.bash.isFile) paths.bash.absolutePath else "/system/bin/sh"
        val result = runner.run(listOf(shell, "-lc", script), paths.environment(), paths.home, timeoutMs)
        log("command exit=${result.exitCode} timeout=${result.timedOut}: ${script.take(160)}")
        return result
    }

    private fun readPid(file: File): Int? {
        if (!file.isFile) return null
        return runCatching { file.readText().trim().toInt() }.getOrNull()
    }

    private fun readExitCode(file: File): Int? {
        if (!file.isFile) return null
        return runCatching { file.readText().trim().toInt() }.getOrNull()
    }

    private fun stoppedMessage(label: String, exitCode: Int, logFile: File): String =
        "$label stopped (code $exitCode)." + tailSuffix(logFile)

    /** Last few useful lines, with harmless xkbcomp noise removed. */
    internal fun filteredLogTail(file: File, lines: Int = LOG_TAIL_LINES): String {
        if (!file.isFile) return ""
        return runCatching {
            file.readLines()
                .asReversed()
                .filterNot { XKB_NOISE.containsMatchIn(it) }
                .take(lines)
                .asReversed()
                .joinToString("\n")
                .trim()
                .take(1_200)
        }.getOrDefault("")
    }

    private fun tailSuffix(file: File): String {
        val tail = filteredLogTail(file)
        return if (tail.isBlank()) "" else "\n$tail"
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun onSurfaceAttached() {
        // The activity owns the surface; the service only observes it.
        publish(_state.value.report, _state.value.status, _state.value.message)
    }

    fun onSurfaceDetached() {
        publish(_state.value.report, _state.value.status, _state.value.message)
    }

    private fun enterSafeMode(report: HealthReport?) {
        softwareRendering?.setSoftware(true)
        paths.safeModeFile.parentFile?.mkdirs()
        paths.safeModeFile.writeText("safe\n")
        publish(report, HealthStatus.FAILED, safeModeMessage(report))
    }

    private fun publish(report: HealthReport?, status: HealthStatus, message: String? = null) {
        val text = message ?: when (status) {
            HealthStatus.HEALTHY -> "Desktop is ready."
            HealthStatus.DEGRADED -> "Desktop is running with reduced graphics."
            HealthStatus.REPAIRING -> "Getting your desktop ready…"
            HealthStatus.DOWN -> "The desktop is not running."
            HealthStatus.FAILED -> failureMessage(report)
        }
        healthStore.save(
            (report ?: HealthReport(status = status, checks = emptyList())).copy(
                status = status,
                timestamp = clock(),
                softwareRendering = softwareRendering?.isSoftware() ?: false,
            ),
        )
        _state.value = DesktopHealthState(
            status = status,
            report = report,
            message = text,
            safeMode = breaker.isSafeMode,
            repairAttempts = breaker.repairAttempts,
            lastRepairAt = lastCheckAt,
            needsUserAction = status == HealthStatus.FAILED,
        )
    }

    private fun failureMessage(report: HealthReport?): String {
        val failing = report?.failingCheck?.title
        return if (failing == null) {
            "The desktop could not start. Open the log for details."
        } else {
            "$failing needs attention. Tap Fix desktop to try again."
        }
    }

    private fun safeModeMessage(report: HealthReport?): String {
        val failing = report?.failingCheck?.title ?: "The desktop"
        return "$failing failed repeatedly. Safe mode is on: software rendering and no autostart apps. " +
            "Tap Fix desktop to try again."
    }

    fun isRepairing(): Boolean = gate.isRepairing
    fun isSafeMode(): Boolean = breaker.isSafeMode
}
