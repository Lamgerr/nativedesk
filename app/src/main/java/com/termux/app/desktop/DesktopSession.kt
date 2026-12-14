package com.termux.app.desktop

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One process group, one script, one check on open. */
class DesktopSession(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val machine: DesktopStateMachine,
    private val socketCheck: (File, Long) -> Boolean = { socket, timeout -> UnixSocketProbe.canConnect(socket, timeout) },
    private val processAlive: (Int) -> Boolean = { File("/proc/$it").exists() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val ensureLoader: () -> Boolean = { true },
    private val log: (String) -> Unit = {},
) {
    private val mutex = Mutex()
    private val firstFrame = AtomicBoolean(false)
    @Volatile private var thermal = 0

    suspend fun ensureRunning(allowStart: Boolean = true): DesktopState = mutex.withLock {
        val existing = check()
        if (existing == null) return@withLock publishRunning()
        if (!allowStart) return@withLock machine.transition(DesktopPhase.STOPPED, existing)
        startLocked("open desktop")
    }

    suspend fun restartOnce(): DesktopState = mutex.withLock {
        run("stop", 12_000, "repair")
        startLocked("repair")
    }

    suspend fun stop(reason: String = "user stop"): DesktopState = mutex.withLock {
        machine.transition(DesktopPhase.STOPPING, "Stopping desktop…")
        run("stop", 12_000, reason)
        firstFrame.set(false)
        machine.transition(DesktopPhase.STOPPED, "Desktop is stopped.")
    }

    fun shouldPostFrame(): Boolean = !firstFrame.get()

    fun onFrame() {
        if (!firstFrame.compareAndSet(false, true)) return
        if (!paths.ndSession.isFile) return
        runner.run(listOf(paths.ndSession.absolutePath, "post-frame"), paths.environment(), paths.home, 5_000)
    }

    suspend fun onThermalStatus(status: Int): DesktopState {
        thermal = status
        val current = machine.current()
        return when {
            status >= 4 -> machine.transition(DesktopPhase.FAILED, "Device is too hot; rendering paused.", "thermal", current.timings, current.softwareRendering, status)
            status >= 3 -> machine.transition(DesktopPhase.FAILED, "Device is hot; rendering paused.", "thermal", current.timings, current.softwareRendering, status)
            else -> machine.transition(DesktopPhase.RUNNING, "Desktop is ready.", null, current.timings, current.softwareRendering, status)
        }
    }

    fun check(): String? {
        if (!paths.xSocket.exists()) return "The X server is not running."
        if (!xAnswers(800)) return "The X server does not answer."
        var pid = readPid(paths.sessionPidFile)
        if (pid == null || !processAlive(pid)) {
            // A dead setsid wrapper can leave the real desktop session running.
            // Recover it before declaring the session down and starting another.
            val discovered = discoverSessionPid()
            if (discovered != null) {
                pid = discovered
                runCatching { paths.sessionPidFile.writeText("$discovered\n") }
            }
        }
        if (pid == null) return "The desktop session pid is missing."
        if (!processAlive(pid)) return "The desktop session is not alive."
        return null
    }

    private fun discoverSessionPid(): Int? {
        if (!paths.bash.isFile) return null
        val result = runner.run(
            listOf(paths.bash.absolutePath, "-lc", "pgrep -f '[x]fce4-session|[o]penbox-session|[d]bus-launch --exit-with-session' | head -n 1"),
            paths.environment(),
            paths.home,
            3_000,
        )
        return result.stdout.trim().toIntOrNull()?.takeIf(processAlive)
    }

    /**
     * LocalSocket can be blocked by SELinux or namespace rules even when the
     * X server is healthy. Fall back to the same X protocol probe the health
     * check uses, otherwise every ensureRunning() would stop a working server.
     */
    private fun xAnswers(timeoutMs: Long): Boolean {
        if (socketCheck(paths.xSocket, timeoutMs)) return true
        if (!paths.bash.isFile) return false
        val result = runner.run(
            listOf(paths.bash.absolutePath, "-lc", "timeout 3 xdpyinfo >/dev/null 2>&1 || timeout 3 xset q >/dev/null 2>&1"),
            paths.environment(),
            paths.home,
            timeoutMs + 1_000,
        )
        return result.succeeded
    }

    private suspend fun startLocked(reason: String): DesktopState {
        if (!ensureLoader()) {
            return machine.transition(
                DesktopPhase.FAILED,
                "The bundled display launcher could not be installed.",
                "loader",
                machine.current().timings,
                isSoftware(),
                thermal,
            )
        }
        firstFrame.set(false)
        machine.transition(DesktopPhase.STARTING, "Starting desktop…", software = isSoftware())
        val started = clock()
        val result = run("start", 120_000, reason)
        if (!result.succeeded) {
            return machine.transition(DesktopPhase.FAILED, cleanError(result), "session", mapOf("start" to clock() - started), isSoftware(), thermal)
        }
        // nd-session start already waits for xdpyinfo. Do not stop a server it
        // just reported healthy because a secondary probe failed; that turned
        // one bad probe into an open/close loop. The supervisor still checks
        // the display on its own schedule and can repair a real failure.
        if (!xAnswers(8_000))
            log("nd-session start succeeded but the secondary display probe did not answer; leaving the server running")
        return machine.transition(DesktopPhase.RUNNING, "Desktop is ready.", null,
            mapOf("start" to clock() - started), isSoftware(), thermal)
    }

    private suspend fun publishRunning(): DesktopState {
        val timings = machine.current().timings
        return machine.transition(DesktopPhase.RUNNING, "Desktop is ready.", null, timings, isSoftware(), thermal)
    }

    private fun run(action: String, timeoutMs: Long, reason: String? = null): CommandResult {
        if (!paths.ndSession.isFile) return CommandResult(127, stderr = "nd-session is missing")
        val command = buildList {
            add(paths.ndSession.absolutePath)
            add(action)
            if (!reason.isNullOrBlank()) add(reason)
        }
        val result = runner.run(
            command,
            paths.environment(),
            paths.home,
            timeoutMs,
        )
        log("nd-session $action${reason?.let { " reason=$it" } ?: ""} exit=${result.exitCode} timeout=${result.timedOut}")
        return result
    }

    private fun cleanError(result: CommandResult): String =
        result.combined().lineSequence().firstOrNull { it.isNotBlank() }?.take(160)
            ?: "The desktop could not start. Open diagnostics for details."

    private fun readPid(file: File): Int? = runCatching { file.readText().trim().toInt() }.getOrNull()

    private fun isSoftware(): Boolean = paths.renderingMode.isFile &&
        runCatching { paths.renderingMode.readText().trim() }.getOrDefault("") == "software"

    /** Blocking local-socket connect with a hard timeout. */
    object UnixSocketProbe {
        fun canConnect(socket: File, timeoutMs: Long): Boolean {
            if (!socket.exists()) return false
            val connected = java.util.concurrent.atomic.AtomicBoolean(false)
            val worker = Thread {
                try {
                    android.net.LocalSocket().use {
                        it.connect(android.net.LocalSocketAddress(socket.absolutePath, android.net.LocalSocketAddress.Namespace.FILESYSTEM))
                        connected.set(true)
                    }
                } catch (_: Throwable) {
                }
            }
            worker.isDaemon = true
            worker.start()
            worker.join(timeoutMs)
            return connected.get()
        }
    }
}
