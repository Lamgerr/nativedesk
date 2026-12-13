package com.termux.app.desktop

import java.io.File

/**
 * Runs the ordered health checks. Each check uses its own CommandRunner call
 * with a hard 3-5 second timeout; the first hard failure stops the sequence.
 */
class DesktopHealthChecker(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val stateStore: StateStore,
    private val surfaceMonitor: SurfaceMonitor,
    private val clock: () -> Long = System::currentTimeMillis,
    private val freeBytes: () -> Long = { paths.usableSpace() },
    private val softwareRendering: () -> Boolean = { false },
    private val sessionBinary: () -> String = { sessionCommand(paths) },
) {
    fun check(requireSurface: Boolean): HealthReport {
        SurfaceStateStore(paths.surfaceFile).write(surfaceMonitor.isAttached(), surfaceMonitor.lastFrameAt())
        val results = ArrayList<CheckResult>()

        fun stopOnFailure(result: CheckResult): Boolean {
            results += result
            return result.status == CheckStatus.FAIL
        }

        if (stopOnFailure(checkPrefix())) return finish(results)
        if (stopOnFailure(checkPackages())) return finish(results)
        if (stopOnFailure(checkDisplay())) return finish(results)
        if (stopOnFailure(checkSession())) return finish(results)
        if (stopOnFailure(checkAudioAndKeyring())) return finish(results)

        // Rendering is a soft failure: switch to software rendering instead of
        // declaring the whole desktop down.
        results += checkRendering()
        results += checkSurface(requireSurface)
        return finish(results)
    }

    private fun finish(results: List<CheckResult>): HealthReport {
        val failing = results.firstOrNull { it.status == CheckStatus.FAIL || it.status == CheckStatus.WARN }
        val status = when {
            results.any { it.status == CheckStatus.FAIL } -> HealthStatus.DOWN
            results.any { it.status == CheckStatus.WARN } -> HealthStatus.DEGRADED
            else -> HealthStatus.HEALTHY
        }
        return HealthReport(
            status = status,
            checks = results,
            failingCheck = failing?.id,
            timestamp = clock(),
            softwareRendering = softwareRendering(),
        )
    }

    private fun checkPrefix(): CheckResult {
        val required = listOf("bash", "apt", "dpkg", "termux-x11")
        for (binary in required) {
            val result = shell("command -v $binary >/dev/null 2>&1", 3_000)
            if (!result.succeeded) return fail(CheckId.PREFIX, "$binary is missing", result)
        }
        val session = sessionBinary()
        val sessionResult = shell("command -v ${quote(session)} >/dev/null 2>&1", 3_000)
        if (!sessionResult.succeeded) return fail(CheckId.PREFIX, "$session is missing", sessionResult)

        val storage = checkStorage(freeBytes(), StorageRequirements.LOW_SPACE_BYTES)
        if (!storage.ok) {
            return CheckResult(
                CheckId.PREFIX,
                CheckStatus.WARN,
                "Only ${formatBytes(storage.freeBytes)} free; " +
                    "at least ${formatBytes(StorageRequirements.LOW_SPACE_BYTES)} is recommended",
            )
        }

        val state = stateStore.load()
        if (!state.isComplete) {
            return fail(CheckId.PREFIX, "Setup is not complete", null)
        }
        return CheckResult(CheckId.PREFIX, CheckStatus.PASS, "Termux, storage and setup state are healthy")
    }

    private fun checkPackages(): CheckResult {
        val audit = shell("dpkg --audit", 4_000)
        if (!audit.succeeded) return fail(CheckId.PACKAGES, "dpkg --audit failed", audit)
        if (audit.stdout.isNotBlank()) return fail(CheckId.PACKAGES, audit.stdout.trim().take(500), audit)
        return CheckResult(CheckId.PACKAGES, CheckStatus.PASS, "dpkg --audit is clean")
    }

    private fun checkDisplay(): CheckResult {
        if (!paths.xSocket.exists()) return fail(CheckId.DISPLAY, "X0 socket is missing", null)

        val answers = shell(
            "xdpyinfo -display ${paths.display} >/dev/null 2>&1 || " +
                "xset -display ${paths.display} q >/dev/null 2>&1",
            4_000,
        )
        if (!answers.succeeded) return fail(CheckId.DISPLAY, "The X server does not answer on ${paths.display}", answers)

        val pid = readPid(paths.xPidFile)
        if (pid == null) return fail(CheckId.DISPLAY, "The X server pidfile is missing", null)
        val alive = shell("kill -0 $pid 2>/dev/null", 3_000)
        if (!alive.succeeded) return fail(CheckId.DISPLAY, "The X server pid $pid is not alive", alive)
        val name = shell("ps -p $pid -o comm= 2>/dev/null", 3_000)
        val processName = name.stdout.trim()
        if (!processName.contains("termux-x11") && !processName.contains("Xwayland") &&
            !processName.contains("Xlorie") && !processName.contains("Loader")) {
            return fail(CheckId.DISPLAY, "pid $pid is not the X server (${processName.ifEmpty { "unknown" }})", name)
        }
        return CheckResult(CheckId.DISPLAY, CheckStatus.PASS, "X server answers on ${paths.display}")
    }

    private fun checkSession(): CheckResult {
        val required = listOf(
            "dbus-daemon" to "D-Bus",
            "xfwm4|openbox|metacity|kwin|mutter|i3|bspwm|awesome|fluxbox|icewm|marco|cinnamon" to "window manager",
            "xfce4-panel|polybar|mate-panel|lxpanel|tint2|plasma" to "panel",
            "thunar|nemo|caja|nautilus|pcmanfm" to "file manager",
        )
        for ((pattern, label) in required) {
            val result = shell("pgrep -f ${quote(selfSafePattern(pattern))} >/dev/null 2>&1", 3_000)
            if (!result.succeeded) return fail(CheckId.SESSION, "The $label is not running", result)
        }
        return CheckResult(CheckId.SESSION, CheckStatus.PASS, "D-Bus and the desktop session are running")
    }

    private fun checkAudioAndKeyring(): CheckResult {
        for (binary in listOf("pulseaudio", "pactl", "dbus-daemon", "gnome-keyring-daemon")) {
            val present = shell("command -v $binary >/dev/null 2>&1", 3_000)
            if (!present.succeeded) {
                return fail(CheckId.AUDIO_KEYRING, "$binary is not installed", present)
            }
        }
        val audio = shell("pactl info >/dev/null 2>&1", 4_000)
        if (!audio.succeeded) return fail(CheckId.AUDIO_KEYRING, "PulseAudio does not answer", audio)

        val keyring = shell("pgrep -f ${quote(selfSafePattern("gnome-keyring-daemon"))} >/dev/null 2>&1", 3_000)
        if (!keyring.succeeded) return fail(CheckId.AUDIO_KEYRING, "The keyring daemon is not running", keyring)

        val gdbus = shell("command -v gdbus >/dev/null 2>&1", 3_000)
        if (!gdbus.succeeded) {
            return CheckResult(CheckId.AUDIO_KEYRING, CheckStatus.WARN, "gdbus is unavailable; keyring lock state was not verified")
        }
        val unlocked = shell(
            "gdbus call --session --dest org.freedesktop.secrets " +
                "--object-path /org/freedesktop/secrets " +
                "--method org.freedesktop.DBus.Peer.Ping >/dev/null 2>&1",
            4_000,
        )
        if (!unlocked.succeeded) return fail(CheckId.AUDIO_KEYRING, "The keyring is locked or unreachable", unlocked)
        return CheckResult(CheckId.AUDIO_KEYRING, CheckStatus.PASS, "Audio and keyring are healthy")
    }

    private fun checkRendering(): CheckResult {
        val glx = shell("command -v glxinfo >/dev/null 2>&1", 3_000)
        if (!glx.succeeded) {
            // A missing test tool is not a broken desktop. Treating it as a
            // warning made the supervisor repair forever on installs without
            // mesa-utils.
            return CheckResult(CheckId.RENDERING, CheckStatus.SKIP, "glxinfo is unavailable; render test skipped")
        }
        val render = shell("glxinfo -B 2>&1", 5_000)
        if (!render.succeeded || render.timedOut) {
            return CheckResult(CheckId.RENDERING, CheckStatus.WARN, "The render test failed; falling back to software rendering")
        }
        val text = render.stdout.lowercase()
        val software = text.contains("llvmpipe") || text.contains("softpipe") || text.contains("software")
        if (softwareRendering()) {
            // The user (or the repair ladder) asked for the safe path. A GPU
            // driver that still works is not a failure.
            return CheckResult(CheckId.RENDERING, CheckStatus.PASS, "Software rendering is enabled")
        }
        if (software) {
            return CheckResult(CheckId.RENDERING, CheckStatus.WARN, "The GPU path is unavailable; falling back to software rendering")
        }
        return CheckResult(CheckId.RENDERING, CheckStatus.PASS, "GPU rendering")
    }

    private fun checkSurface(requireSurface: Boolean): CheckResult {
        if (!requireSurface) return CheckResult(CheckId.SURFACE, CheckStatus.SKIP, "Display is not visible")
        if (!surfaceMonitor.isAttached()) return fail(CheckId.SURFACE, "No display surface is attached", null)
        val age = clock() - surfaceMonitor.lastFrameAt()
        if (age > SURFACE_FRAME_TIMEOUT_MS) {
            return fail(CheckId.SURFACE, "No frame received for ${age / 1000}s", null)
        }
        return CheckResult(CheckId.SURFACE, CheckStatus.PASS, "A frame was received ${age / 1000}s ago")
    }

    private fun fail(id: CheckId, detail: String, result: CommandResult?): CheckResult =
        CheckResult(id, CheckStatus.FAIL, detail, result?.timedOut ?: false)

    private fun shell(script: String, timeoutMs: Long): CommandResult {
        val shell = if (paths.bash.isFile) paths.bash.absolutePath else "/system/bin/sh"
        return runner.run(listOf(shell, "-lc", script), paths.environment(), paths.home, timeoutMs)
    }

    private fun readPid(file: File): Int? {
        if (!file.isFile) return null
        return runCatching { file.readText().trim().toInt() }.getOrNull()
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** A regex whose own text cannot match the shell command that runs it. */
    private fun selfSafePattern(pattern: String): String =
        pattern.split("|").joinToString("|") { part ->
            if (part.length > 1) "[" + part.take(1) + "]" + part.drop(1) else part
        }

    private companion object {
        const val SURFACE_FRAME_TIMEOUT_MS = 10_000L
    }
}
