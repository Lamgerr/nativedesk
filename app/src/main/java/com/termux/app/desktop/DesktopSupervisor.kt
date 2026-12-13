package com.termux.app.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The only code allowed to start, stop or repair desktop components.
 *
 * It is deliberately synchronous: the Android service calls it from a
 * background thread, and unit tests can drive it with a fake CommandRunner.
 */
class DesktopSupervisor(
    private val paths: DesktopPaths,
    private val stateStore: StateStore,
    private val checker: DesktopHealthChecker,
    private val ladder: RepairLadder,
    private val healthStore: HealthStore,
    private val installLock: InstallLock,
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
     * Fast path used on app open and onNewIntent. If the desktop is healthy it
     * only re-checks; otherwise it runs one repair cycle.
     */
    @Synchronized
    fun ensureRunning(requireSurface: Boolean): DesktopHealthState {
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
        return repair(report)
    }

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
