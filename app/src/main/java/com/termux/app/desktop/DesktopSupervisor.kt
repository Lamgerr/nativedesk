package com.termux.app.desktop

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.ArrayDeque

enum class HealthStatus(val key: String, val exitCode: Int) {
    HEALTHY("healthy", 0),
    DEGRADED("degraded", 1),
    DOWN("down", 2),
    REPAIRING("repairing", 1),
    FAILED("failed", 2),
}

data class HealthCheck(
    val name: String,
    val ok: Boolean,
    val detail: String,
    val hard: Boolean = true,
)

data class HealthReport(
    val status: HealthStatus = HealthStatus.DOWN,
    val failingCheck: String? = "prefix",
    val message: String = "Desktop is not ready.",
    val checks: List<HealthCheck> = emptyList(),
    val timestamp: Long = 0L,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "schema" to 1,
        "status" to status.key,
        "exitCode" to status.exitCode,
        "failingCheck" to failingCheck,
        "message" to message,
        "timestamp" to timestamp,
        "checks" to checks.map { mapOf("name" to it.name, "ok" to it.ok, "hard" to it.hard, "detail" to it.detail) },
    )
}

class HealthStore(private val file: File) {
    /** Atomic, concurrency-safe and never allowed to crash the desktop service. */
    @Synchronized
    fun write(report: HealthReport) {
        val parent = file.parentFile ?: return
        if (!parent.isDirectory && !parent.mkdirs()) return
        val payload = MiniJson.stringify(report.toMap())
        val temp = runCatching { File.createTempFile("health-", ".tmp", parent) }.getOrNull() ?: return
        try {
            temp.writeText(payload)
            if (!temp.renameTo(file)) file.writeText(payload)
        } catch (_: Throwable) {
            // A read-only or full filesystem must not take down the app.
        } finally {
            temp.delete()
        }
    }
}

/**
 * The only code that decides whether the desktop is usable and, if not, which
 * repair rung to try. Shell access is entirely behind CommandRunner so every
 * check and rung is unit-testable without a device.
 */
class DesktopSupervisor(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val session: DesktopSession,
    private val stateStore: StateStore,
    private val store: HealthStore = HealthStore(paths.healthFile),
    private val surface: SurfaceMonitor = DesktopRuntime.surfaceMonitor,
    private val freeBytes: () -> Long = { paths.usableSpace() },
    private val processName: (Int) -> String? = { pid ->
        runCatching { File("/proc/$pid/comm").readText().trim() }.getOrNull()
    },
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    private val _health = MutableStateFlow(HealthReport())
    val health: StateFlow<HealthReport> = _health.asStateFlow()

    private val repairLock = InstallLock(paths.repairLockFile)
    private val repairTimes = ArrayDeque<Long>()
    private var repairing = false
    private var consecutiveFailures = 0
    private var nextRepairAt = 0L

    suspend fun check(requireSurface: Boolean = false): HealthReport = withContext(Dispatchers.IO) {
        val checks = mutableListOf<HealthCheck>()
        var degraded = false

        fun add(name: String, ok: Boolean, detail: String, hard: Boolean = true): Boolean {
            checks += HealthCheck(name, ok, detail, hard)
            if (!ok && !hard) degraded = true
            return ok || !hard
        }

        val state = stateStore.load()
        val prefixProbe = run("command -v bash apt dpkg nd-x11 nd-session >/dev/null 2>&1", 4_000)
        val prefixOk = paths.bash.isFile && paths.apt.isFile && paths.dpkg.isFile &&
            paths.xServer.isFile && paths.ndSession.isFile && prefixProbe.succeeded
        if (!add("prefix", prefixOk, if (prefixOk) "Required binaries are present." else "A required desktop binary is missing.")) {
            return@withContext publish(checks, "prefix", "Desktop files are incomplete.", degraded)
        }
        if (!add("storage", freeBytes() > 500L * 1024L * 1024L,
                "Free storage is ${formatBytes(freeBytes())}; at least 500 MB is required.")) {
            return@withContext publish(checks, "storage", "Storage is full.", degraded)
        }
        if (!add("setup", state.isComplete, "Setup is not complete.")) {
            return@withContext publish(checks, "setup", "Finish setup first.", degraded)
        }

        val audit = run("dpkg --audit", 5_000)
        if (!add("packages", audit.succeeded, audit.combined().ifBlank { "dpkg --audit is clean." })) {
            return@withContext publish(checks, "packages", "Packages need repair.", degraded)
        }

        val display = checkDisplay()
        if (!add("display", display.first, display.second)) {
            return@withContext publish(checks, "display", "The display server is not answering.", degraded)
        }

        val sessionCheck = checkSession()
        if (!add("session", sessionCheck.first, sessionCheck.second)) {
            return@withContext publish(checks, "session", "The desktop session is not running.", degraded)
        }

        val audio = run("pactl info", 4_000)
        if (!add("audio", audio.succeeded, audio.combined().ifBlank { "Audio is not answering." }, hard = false)) {
            degraded = true
        }
        val keyring = run("pgrep -f '[g]nome-keyring-daemon'", 3_000)
        add("keyring", keyring.succeeded, if (keyring.succeeded) "Keyring is running." else "Keyring is not running.", hard = false)

        val render = run("timeout 5 glxinfo -B", 6_000)
        if (!render.succeeded) {
            degraded = true
            checks += HealthCheck("rendering", false, "Hardware rendering failed; software fallback is available.", hard = false)
        } else {
            checks += HealthCheck("rendering", true, "Rendering responds.", hard = false)
        }

        if (requireSurface) {
            val attached = surface.isAttached()
            val age = if (attached) clock() - surface.lastFrameAt() else Long.MAX_VALUE
            if (!add("surface", attached && age <= 5_000, "No frame arrived in the last 5 seconds.")) {
                return@withContext publish(checks, "surface", "The display surface stopped drawing.", degraded)
            }
        }

        return@withContext publish(checks, null, if (degraded) "Desktop is running with reduced performance." else "Desktop is healthy.", degraded)
    }

    /**
     * Runs one rung at a time and re-checks after each. Never runs two repairs
     * at once and never touches a running setup.
     */
    suspend fun repair(report: HealthReport? = null): HealthReport {
        val state = stateStore.load()
        if (!state.isComplete || state.status == InstallStatus.RUNNING) {
            log("repair refused: setup is not complete")
            return publish(listOf(HealthCheck("setup", false, "Setup is still running.")), "setup", "Finish setup first.", false)
        }
        if (repairing) return _health.value
        val handle = repairLock.tryAcquire(now = clock()) ?: run {
            log("repair skipped: another repair owns the lock")
            return _health.value
        }
        repairing = true
        try {
            val now = clock()
            if (now < nextRepairAt) {
                log("repair backed off until ${nextRepairAt - now} ms from now")
                return _health.value
            }
            repairTimes.removeAll { it < now - 5 * 60_000L }
            if (repairTimes.size >= 3) {
                enterSafeMode()
                return publish(listOf(HealthCheck("crash-loop", false, "Three repairs in five minutes.")), "crash-loop", "Safe mode: automatic repair paused.", false, HealthStatus.FAILED)
            }
            repairTimes.addLast(now)
            val before = report ?: check()
            val failing = before.failingCheck ?: "session"
            _health.value = HealthReport(HealthStatus.REPAIRING, failing, "Repairing the desktop…", before.checks, now)
            log("repair start: failing=$failing")

            val rungs: List<Pair<String, suspend () -> Unit>> = listOf(
                "component" to { restartComponent(failing) },
                "session" to { session.restartOnce() },
                "x-session" to { clearAndRestart() },
                "software" to { useSoftwareRendering() },
                "packages" to { repairPackages() },
                "config" to { resetDesktopConfig() },
            )
            for ((name, action) in rungs) {
                log("repair rung: $name")
                action()
                val after = check()
                if (after.status == HealthStatus.HEALTHY || after.status == HealthStatus.DEGRADED) {
                    consecutiveFailures = 0
                    nextRepairAt = 0L
                    log("repair succeeded at rung $name")
                    return after
                }
            }
            consecutiveFailures++
            nextRepairAt = clock() + minOf(30_000L, 1_000L shl minOf(consecutiveFailures, 5))
            log("repair failed: $failing")
            return publish(before.checks, failing, "The desktop needs attention.", false, HealthStatus.FAILED)
        } finally {
            repairing = false
            handle.close()
        }
    }

    private fun publish(
        checks: List<HealthCheck>,
        failing: String?,
        message: String,
        degraded: Boolean,
        forced: HealthStatus? = null,
    ): HealthReport {
        val status = forced ?: when {
            failing != null -> HealthStatus.DOWN
            degraded -> HealthStatus.DEGRADED
            else -> HealthStatus.HEALTHY
        }
        val report = HealthReport(status, failing, message, checks, clock())
        _health.value = report
        store.write(report)
        return report
    }

    private fun checkDisplay(): Pair<Boolean, String> {
        if (!paths.xSocket.exists()) return false to "The X socket is missing."
        val probe = run("xdpyinfo >/dev/null 2>&1 || xset q >/dev/null 2>&1", 4_000)
        if (!probe.succeeded) return false to "The X server does not answer."
        val pid = runCatching { paths.xPidFile.readText().trim().toInt() }.getOrNull()
            ?: return false to "The X pid file is missing."
        val name = processName(pid) ?: return false to "The X process is not alive."
        if (!name.contains("app_process") && !name.contains("Xwayland") && !name.contains("nd-x11"))
            return false to "The X pid belongs to another process."
        return true to "The X server answers on :0."
    }

    private fun checkSession(): Pair<Boolean, String> {
        val pid = runCatching { paths.sessionPidFile.readText().trim().toInt() }.getOrNull()
            ?: return false to "The session pid is missing."
        if (processName(pid) == null) return false to "The session process is not alive."
        val processes = listOf(
            "dbus" to "pgrep -f '[d]bus-daemon'",
            "window manager" to "pgrep -f '[x]fwm4|[o]penbox'",
            "panel" to "pgrep -f '[x]fce4-panel|[p]olybar'",
            "file manager" to "pgrep -f '[t]hunar|[n]emo|[c]aja'",
        )
        for ((label, command) in processes) {
            if (!run(command, 3_000).succeeded) return false to "$label is not running."
        }
        return true to "Session, window manager, panel and file manager are running."
    }

    private suspend fun restartComponent(failing: String) {
        when (failing) {
            "audio" -> run("pulseaudio --start --exit-idle-time=-1", 5_000)
            "keyring" -> run("gnome-keyring-daemon --start --components=secrets", 5_000)
            "rendering" -> useSoftwareRendering()
            "display", "session", "surface" -> session.restartOnce()
            else -> Unit
        }
    }

    private suspend fun clearAndRestart() {
        session.stop("repair: reset X")
        paths.xSocket.delete()
        paths.xLock.delete()
        paths.sessionPidFile.delete()
        paths.sessionGroupFile.delete()
        paths.xPidFile.delete()
        paths.xSocket.parentFile?.mkdirs()
        session.ensureRunning(allowStart = true)
    }

    private suspend fun useSoftwareRendering() {
        paths.renderingMode.writeText("software\n")
        paths.safeModeFile.parentFile?.mkdirs()
        session.restartOnce()
    }

    private suspend fun repairPackages() {
        run("dpkg --configure -a", 30_000)
        run("apt --fix-broken install -y", 60_000)
        session.restartOnce()
    }

    private suspend fun resetDesktopConfig() {
        File(paths.home, ".config/xfce4").deleteRecursively()
        File(paths.home, ".cache/sessions").deleteRecursively()
        session.restartOnce()
    }

    private fun enterSafeMode() {
        paths.safeModeFile.writeText("1\n")
        paths.renderingMode.writeText("software\n")
        log("safe mode enabled after repeated repairs")
    }

    private fun run(command: String, timeoutMs: Long): CommandResult {
        val shell = if (paths.bash.isFile) paths.bash.absolutePath else "/system/bin/sh"
        return runner.run(listOf(shell, "-lc", command), paths.environment(), paths.home, timeoutMs)
    }
}
