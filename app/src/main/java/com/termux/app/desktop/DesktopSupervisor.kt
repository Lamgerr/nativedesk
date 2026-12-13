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
private const val SESSION_READY_TIMEOUT_MS = 10_000L
private const val SESSION_READY_POLL_MS = 250L

class DesktopSupervisor(
    private val paths: DesktopPaths,
    private val stateStore: StateStore,
    private val checker: DesktopHealthChecker,
    private val ladder: RepairLadder,
    private val healthStore: HealthStore,
    private val installLock: InstallLock,
    private val runner: CommandRunner = ProcessCommandRunner(),
    private val starter: DesktopStarter = NoopDesktopStarter,
    private val softwareRendering: SoftwareRenderingStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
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

    private fun startDesktopComponents(): Boolean {
        cleanupStaleDisplay()
        if (!socketAnswers()) {
            if (!starter.startXServer()) {
                return failStart("The X server could not be started. Open the log for details.")
            }
            if (!waitForXSocket()) {
                return failStart("The display did not start within 10 seconds. " + tail(paths.x11Log))
            }
        }
        if (!sessionReady()) {
            if (!starter.startDesktopSession()) {
                return failStart("The desktop session could not be started. Open the log for details.")
            }
            if (!waitForSession()) {
                return failStart("The desktop session did not start within 10 seconds. " + tail(paths.sessionLog))
            }
            // The session writes its pid before the window manager and panel
            // finish starting. Give the checker a bounded window so the
            // display does not attach to a half-started desktop.
            val deadline = System.currentTimeMillis() + SESSION_READY_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                val report = checker.check(false)
                if (report.status == HealthStatus.HEALTHY || report.status == HealthStatus.DEGRADED) break
                Thread.sleep(SESSION_READY_POLL_MS)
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

    private fun socketAnswers(): Boolean {
        if (!paths.xSocket.exists()) return false
        return runShell(
            "xdpyinfo -display ${quote(paths.display)} >/dev/null 2>&1 || " +
                "xset -display ${quote(paths.display)} q >/dev/null 2>&1",
            4_000,
        ).succeeded
    }

    private fun waitForXSocket(): Boolean {
        val script = "i=0; while [ \"${'$'}i\" -lt 100 ]; do " +
            "if [ -S ${quote(paths.xSocket.absolutePath)} ]; then " +
            "if command -v xdpyinfo >/dev/null 2>&1; then " +
            "xdpyinfo -display ${quote(paths.display)} >/dev/null 2>&1 && exit 0; " +
            "elif command -v xset >/dev/null 2>&1; then " +
            "xset -display ${quote(paths.display)} q >/dev/null 2>&1 && exit 0; " +
            "else exit 0; fi; fi; i=${'$'}((i + 1)); sleep 0.1; done; exit 1"
        return runShell(script, 10_500).succeeded
    }

    private fun sessionReady(): Boolean {
        val pid = readPid(paths.desktopPidFile) ?: return false
        return runShell("kill -0 $pid 2>/dev/null", 3_000).succeeded
    }

    private fun waitForSession(): Boolean {
        val script = "i=0; while [ \"${'$'}i\" -lt 100 ]; do " +
            "if [ -f ${quote(paths.desktopPidFile.absolutePath)} ] && " +
            "kill -0 \"${'$'}(cat ${quote(paths.desktopPidFile.absolutePath)} 2>/dev/null)\" 2>/dev/null; " +
            "then exit 0; fi; i=${'$'}((i + 1)); sleep 0.1; done; exit 1"
        return runShell(script, 10_500).succeeded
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

    private fun tail(file: File, lines: Int = 8): String {
        if (!file.isFile) return "No log was written."
        return runCatching { file.readLines().takeLast(lines).joinToString("\n") }
            .getOrDefault("The log could not be read.")
            .take(1_500)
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
