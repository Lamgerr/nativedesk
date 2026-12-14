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
    private val repairStateStore = RepairStateStore(paths.repairStateFile)
    private val repairTimes = ArrayDeque<Long>()
    private var repairing = false
    private var consecutiveFailures = 0
    @Volatile private var nextRepairAt = 0L

    suspend fun check(requireSurface: Boolean = false, recordFailures: Boolean = true): HealthReport {
        // Failures are published as DOWN. Repair policy (cooldown, one rung per
        // invocation and the 3-in-5-minutes breaker) lives in repair(), not in
        // the check itself. Pausing checks here made the UI look degraded while
        // a hard failure was still present and removed the manual action path.
        return checkInternal(requireSurface)
    }

    private suspend fun checkInternal(requireSurface: Boolean): HealthReport = withContext(Dispatchers.IO) {
        val checks = mutableListOf<HealthCheck>()
        var degraded = false

        fun add(name: String, ok: Boolean, detail: String, hard: Boolean = true): Boolean {
            checks += HealthCheck(name, ok, detail, hard)
            if (!ok && !hard) degraded = true
            return ok || !hard
        }

        val state = stateStore.load()
        val prefixProbe = run("command -v bash apt dpkg nd-x11 nd-session termux-x11 >/dev/null 2>&1", 4_000)
        val prefixOk = paths.bash.isFile && paths.apt.isFile && paths.dpkg.isFile &&
            paths.xServer.isFile && paths.ndSession.isFile && paths.termuxX11.isFile && prefixProbe.succeeded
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

        // dpkg --audit reports packages that need attention but does not mean a
        // running desktop is unusable. Treating it as a hard failure made the
        // startup health check restart a perfectly good session.
        val audit = run("dpkg --audit", 5_000)
        add("packages", audit.succeeded, audit.combined().ifBlank { "dpkg --audit is clean." }, hard = false)

        val display = checkDisplay()
        if (!add("display", display.first, display.second)) {
            return@withContext publish(checks, "display", "The display server is not answering.", degraded)
        }

        // D-Bus is required for an interactive session. For XFCE the core
        // components decide whether the desktop is usable; xfdesktop, polkit
        // and thunar are informational and only lower the result to DEGRADED.
        var sessionPid = runCatching { paths.sessionPidFile.readText().trim().toInt() }.getOrNull()
        var sessionName = sessionPid?.let(processName)
        if (sessionName == null) {
            // setsid may leave a dead wrapper pid behind while the real desktop
            // session is still running. Recover it instead of restarting X.
            val discovered = discoverSessionPid()
            if (discovered != null) {
                sessionPid = discovered
                sessionName = processName(discovered)
                runCatching { paths.sessionPidFile.writeText("$discovered\n") }
            }
        }
        if (!add("session", sessionName != null,
                if (sessionPid == null) "The session pid is missing." else "The session process is not alive.")) {
            return@withContext publish(checks, "session", "The desktop session is not running.", degraded)
        }
        val dbus = run("pgrep -f '[d]bus-daemon'", 3_000)
        if (!add("dbus", dbus.succeeded, if (dbus.succeeded) "D-Bus is running." else "D-Bus is not running.")) {
            return@withContext publish(checks, "dbus", "The desktop session bus is not running.", degraded)
        }
        val desktop = readConfigValue(paths.profile, "de_name", "xfce")
        if (desktop == "xfce") {
            // Only the session process itself is authoritative. XFCE starts the
            // window manager and panel a few seconds later; treating that normal
            // startup window as FAILED caused a restart loop over a working X
            // server. They now lower the result to DEGRADED.
            val coreOk = coreComponents.all(::isProcessRunning)
            if (!add("core-components", coreOk,
                    if (coreOk) "Core desktop components are running." else "The window manager or panel is not running.",
                    hard = true)) {
                return@withContext publish(checks, "core-components", "The window manager or panel is not running.", degraded)
            }
            val optionalOk = optionalComponents.all(::isProcessRunning)
            add("optional-components", optionalOk,
                if (optionalOk) "Optional desktop components are running." else "Optional desktop components are not running.", hard = false)
        } else {
            val wmPattern = when (desktop) {
                "lxqt", "plasma" -> "[o]penbox|[k]win_x11"
                "mate" -> "[m]arco"
                "cinnamon" -> "[c]innamon"
                "gnome" -> "[g]nome-shell"
                "openbox" -> "[o]penbox"
                "i3wm" -> "[i]3"
                "awesome" -> "[a]wesome"
                "bspwm" -> "[b]spwm"
                "dwm" -> "[d]wm"
                "fluxbox" -> "[f]luxbox"
                "icewm" -> "[i]cewm"
                "wmaker" -> "[w]maker"
                else -> "[x]fwm4"
            }
            val wm = run("pgrep -f '$wmPattern'", 3_000)
            if (!add("window-manager", wm.succeeded,
                    if (wm.succeeded) "Window manager is running." else "Window manager is not running.")) {
                return@withContext publish(checks, "window-manager", "The window manager is not running.", degraded)
            }
            val panelPattern = when (desktop) {
                "lxqt" -> "[l]xqt-panel"
                "mate" -> "[m]ate-panel"
                "plasma" -> "[p]lasmashell"
                "cinnamon" -> "[c]innamon"
                else -> "[x]fce4-panel|[p]olybar"
            }
            val panel = run("pgrep -f '$panelPattern'", 3_000)
            if (!add("panel", panel.succeeded, if (panel.succeeded) "Panel is running." else "Panel is not running.")) {
                return@withContext publish(checks, "panel", "The desktop panel is not running.", degraded)
            }
            val fileManagerPattern = when (desktop) {
                "lxqt" -> "[p]cmanfm-qt"
                "mate" -> "[c]aja"
                "plasma" -> "[d]olphin|[n]autilus"
                "cinnamon" -> "[n]emo"
                "gnome" -> "[n]autilus"
                else -> "[t]hunar|[n]emo|[c]aja"
            }
            val fileManager = run("pgrep -f '$fileManagerPattern'", 3_000)
            add("file-manager", fileManager.succeeded, if (fileManager.succeeded) "File manager is running." else "File manager is not running yet.", hard = false)
            val desktopPattern = when (desktop) {
                "lxqt" -> "[p]cmanfm-qt"
                "mate" -> "[c]aja"
                "plasma" -> "[p]lasmashell"
                "cinnamon" -> "[n]emo"
                "gnome" -> "[n]autilus"
                else -> ""
            }
            if (desktopPattern.isNotEmpty()) {
                val desktopProcess = run("pgrep -f '$desktopPattern'", 3_000)
                add("desktop", desktopProcess.succeeded,
                    if (desktopProcess.succeeded) "Desktop window is running." else "Desktop window is not running yet.", hard = false)
            }
        }

        val audio = run("pactl info", 4_000)
        if (!add("audio", audio.succeeded, audio.combined().ifBlank { "Audio is not answering." }, hard = false)) {
            degraded = true
        }
        val keyring = run("pgrep -f '[g]nome-keyring-daemon'", 3_000)
        add("keyring", keyring.succeeded, if (keyring.succeeded) "Keyring is running." else "Keyring is not running.", hard = false)

        // Do not run glxinfo here. On some drivers it can crash the X server,
        // which looked like the desktop dying a few seconds after it started.
        // Surface frames are the real rendering signal; this is only a cheap
        // protocol liveness probe.
        val render = run("timeout 5 xset q", 5_000)
        if (!render.succeeded) {
            degraded = true
            checks += HealthCheck("rendering", false, "Rendering did not answer; software fallback is available.", hard = false)
        } else {
            checks += HealthCheck("rendering", true, "Rendering responds.", hard = false)
        }

        if (requireSurface) {
            val attached = surface.isAttached()
            val age = if (attached) clock() - surface.lastFrameAt() else Long.MAX_VALUE
            // A freshly attached surface has no frame yet. Missing one frame is
            // not a dead desktop; keep it informational so opening the display
            // does not immediately show a failure or restart a healthy session.
            if (!add("surface", attached && age <= 5_000,
                    if (attached) "No frame arrived in the last 5 seconds." else "Display surface is not attached yet.",
                    hard = requireSurface && attached)) {
                return@withContext publish(checks, "surface", "The display is not receiving frames.", degraded)
            }
        }

        return@withContext publish(checks, null, if (degraded) "Desktop is running with reduced performance." else "Desktop is healthy.", degraded)
    }

    /**
     * Runs one rung at a time and re-checks after each. Never runs two repairs
     * at once and never touches a running setup.
     */
    suspend fun repair(report: HealthReport? = null, force: Boolean = false): HealthReport {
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
            // Manual "Fix desktop" always bypasses the cooldown, but never the
            // lock or the crash-loop breaker.
            if (!force && now < nextRepairAt) {
                log("repair cooldown: ${nextRepairAt - now} ms remaining")
                return _health.value
            }
            if (!force && paths.safeModeFile.isFile) {
                log("repair skipped: safe mode is active")
                return _health.value
            }
            repairTimes.removeAll { it < now - 5 * 60_000L }
            if (repairTimes.size >= 3) {
                enterSafeMode()
                return publish(listOf(HealthCheck("crash-loop", false, "Three repairs in five minutes.")), "crash-loop", "Safe mode: automatic repair paused.", false, HealthStatus.FAILED)
            }
            val before = report ?: check(recordFailures = false)
            if (before.status == HealthStatus.HEALTHY || before.status == HealthStatus.DEGRADED) {
                clearRepairCounters()
                return before
            }
            val failing = before.failingCheck ?: "session"
            var repairState = repairStateStore.load()
            if (repairState.failingCheck != failing) {
                repairState = RepairState(failingCheck = failing)
                repairStateStore.save(repairState)
            }
            val rungs = repairRungs(failing)
            if (force && repairState.rungIndex >= rungs.size) {
                // A manual retry gets a fresh ladder after a previous run was
                // exhausted; automatic repairs still stop and ask the user.
                repairState = RepairState(failingCheck = failing)
                repairStateStore.save(repairState)
            }
            if (repairState.rungIndex >= rungs.size) {
                log("repair exhausted: failing=$failing rungs=${rungs.size}")
                return publish(before.checks, failing, "The desktop needs attention.", false, HealthStatus.FAILED)
            }
            repairTimes.addLast(now)
            val rung = rungs[repairState.rungIndex]
            _health.value = HealthReport(HealthStatus.REPAIRING, failing, "Repairing the desktop…", before.checks, now)
            log("repair start: failing=$failing rung=${rung.name} (${repairState.rungIndex + 1}/${rungs.size})")
            rung.action()
            repairStateStore.save(repairState.copy(rungIndex = repairState.rungIndex + 1, attempts = repairState.attempts + 1, timestamp = clock()))
            val after = check(recordFailures = false)
            if (after.status == HealthStatus.HEALTHY || after.status == HealthStatus.DEGRADED) {
                clearRepairCounters()
                log("repair succeeded at rung ${rung.name}")
                return after
            }
            // A different failing check is a new episode: start at rung one.
            if (after.failingCheck != failing) {
                repairStateStore.save(RepairState(failingCheck = after.failingCheck, timestamp = clock()))
                nextRepairAt = clock() + 60_000L
                log("repair moved to a new failing check: ${after.failingCheck}")
                return after
            }
            consecutiveFailures++
            nextRepairAt = clock() + backoffMs(repairState.attempts + 1)
            if (repairState.rungIndex + 1 >= rungs.size) {
                log("repair exhausted after rung ${rung.name}: failing=$failing")
                return publish(after.checks, failing, "The desktop needs attention.", false, HealthStatus.FAILED)
            }
            log("repair rung ${rung.name} did not fix $failing; next rung is persisted")
            return after
        } finally {
            repairing = false
            handle.close()
        }
    }

    private data class RepairRung(val name: String, val action: suspend () -> Unit)

    private fun repairRungs(failing: String): List<RepairRung> = listOf(
        RepairRung("component") { restartComponent(failing) },
        RepairRung("session") { session.restartOnce() },
        RepairRung("x-session") { clearAndRestart() },
        RepairRung("software") { useSoftwareRendering() },
        RepairRung("packages") { repairPackages() },
        RepairRung("config") { resetDesktopConfig() },
    )

    private fun backoffMs(attempts: Int): Long {
        val exponent = (attempts - 1).coerceIn(0, 4)
        return (60_000L shl exponent).coerceAtMost(15 * 60_000L)
    }

    private fun clearRepairCounters() {
        repairTimes.clear()
        consecutiveFailures = 0
        nextRepairAt = 0L
        repairStateStore.clear()
        runCatching { paths.safeModeFile.delete() }
    }

    /** Called by the UI after the user leaves safe mode; the next repair starts at rung one. */
    fun clearSafeMode() {
        runCatching { paths.safeModeFile.delete() }
        runCatching { paths.renderingMode.delete() }
        clearRepairCounters()
    }

    fun repairState(): RepairState = repairStateStore.load()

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
        var pid = runCatching { paths.xPidFile.readText().trim().toInt() }.getOrNull()
        var name = pid?.let(processName)
        if (name == null) {
            // setsid can leave a dead wrapper pid in the file while the real
            // app_process child owns the socket. Recover the real pid instead
            // of reporting a healthy display as down.
            val discovered = discoverXpid()
            if (discovered != null) {
                pid = discovered
                name = processName(discovered)
                runCatching { paths.xPidFile.writeText("$discovered\n") }
            }
        }
        if (pid == null || name == null) return false to "The X pid file is missing."
        if (!name.contains("termux-x11") && !name.contains("app_process") && !name.contains("Xwayland") && !name.contains("nd-x11"))
            return false to "The X pid belongs to another process."
        return true to "The X server answers on :0."
    }

    private fun discoverXpid(): Int? {
        val result = run("pgrep -f '[t]ermux-x11 :0' | head -n 1", 3_000)
        return result.stdout.trim().toIntOrNull()
    }

    private fun discoverSessionPid(): Int? {
        val result = run("pgrep -f '[x]fce4-session|[o]penbox-session|[d]bus-launch --exit-with-session' | head -n 1", 3_000)
        return result.stdout.trim().toIntOrNull()
    }

    private suspend fun restartComponent(failing: String) {
        when (failing) {
            "audio" -> run("pulseaudio --start --exit-idle-time=-1", 5_000)
            "keyring" -> run("gnome-keyring-daemon --start --components=secrets", 5_000)
            "rendering" -> useSoftwareRendering()
            "packages" -> repairPackages()
            "display" -> {
                // Reuse a live server. Only restart when the X socket is truly
                // gone, otherwise every transient probe would kill the session.
                session.ensureRunning(allowStart = true)
                if (!checkDisplay().first) session.restartOnce()
            }
            "session", "dbus", "window-manager", "core-components", "surface" -> session.restartOnce()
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

    private fun isProcessRunning(name: String): Boolean {
        if (name.isEmpty()) return false
        val pattern = "[${name.first()}]${name.drop(1)}"
        return run("pgrep -f '$pattern'", 3_000).succeeded
    }

    private fun run(command: String, timeoutMs: Long): CommandResult {
        val shell = if (paths.bash.isFile) paths.bash.absolutePath else "/system/bin/sh"
        return runner.run(listOf(shell, "-lc", command), paths.environment(), paths.home, timeoutMs)
    }

    companion object {
        /** XFCE needs these before the desktop can be considered usable. */
        val coreComponents = listOf("xfce4-session", "xfwm4", "xfce4-panel")

        /** Missing optional components only reduce the status to DEGRADED. */
        val optionalComponents = listOf("xfdesktop", "polkit-gnome-authentication-agent-1", "thunar")

        /**
         * DOWN is a hard failure and gets one automatic rung. FAILED means the
         * ladder is exhausted and needs the user; DEGRADED is still usable.
         */
        fun shouldAutoRepair(status: HealthStatus): Boolean = status == HealthStatus.DOWN
    }
}
