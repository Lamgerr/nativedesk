package com.termux.app.desktop

enum class RepairRung(val title: String) {
    COMPONENT("Restart the failed component"),
    SESSION("Restart the desktop session"),
    HARD_RESET("Restart the X server and session"),
    SOFTWARE_RENDERING("Switch to software rendering"),
    PACKAGES("Repair packages and resume setup"),
    RESET_CONFIG("Reset desktop configuration"),
    FAILED("Ask the user"),
}

fun interface MissingStepRepair {
    fun runMissingSteps(): Boolean
}

/**
 * The repair ladder. It only runs commands through CommandRunner; the
 * supervisor re-checks health after each rung and stops as soon as it is
 * healthy.
 */
class RepairLadder(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val softwareRendering: SoftwareRenderingStore,
    private val missingSteps: MissingStepRepair? = null,
    private val starter: DesktopStarter? = null,
    private val log: (String) -> Unit = {},
) {
    fun execute(rung: RepairRung, failingCheck: CheckId?): Boolean {
        log("repair rung: ${rung.name} (${failingCheck?.key ?: "unknown"})")
        return when (rung) {
            RepairRung.COMPONENT -> restartComponent(failingCheck)
            RepairRung.SESSION -> restartSession()
            RepairRung.HARD_RESET -> hardReset()
            RepairRung.SOFTWARE_RENDERING -> switchToSoftware()
            RepairRung.PACKAGES -> repairPackages()
            RepairRung.RESET_CONFIG -> resetDesktopConfig()
            RepairRung.FAILED -> false
        }
    }

    private fun restartComponent(failingCheck: CheckId?): Boolean = when (failingCheck) {
        CheckId.DISPLAY -> restartX()
        CheckId.SESSION, CheckId.SURFACE -> restartSession()
        CheckId.AUDIO_KEYRING -> restartAudioAndKeyring()
        else -> false
    }

    private fun restartX(): Boolean {
        run("pkill -f '[t]ermux-x11|[X]wayland' 2>/dev/null || true", 5_000)
        // The old session cannot survive losing its X server. Leaving its
        // children behind makes the next session hit "another window manager"
        // and "another desktop manager" errors.
        killSessionProcesses()
        cleanupDisplayFiles()
        return startDesktop()
    }

    private fun restartSession(): Boolean {
        killSessionProcesses()
        return if (starter != null) starter.startDesktopSession() else startDesktop()
    }

    private fun hardReset(): Boolean {
        run("pkill -f '[t]ermux-x11|[X]wayland' 2>/dev/null || true", 5_000)
        killSessionProcesses(8_000)
        cleanupDisplayFiles()
        return startDesktop()
    }

    private fun killSessionProcesses(timeoutMs: Long = 5_000): CommandResult =
        run(
            "pkill -f '[x]fce4-session|[x]fwm4|[x]fce4-panel|[x]fdesktop|[x]fsettingsd|" +
                "[x]fce4-power-manager|[x]fce4-notifyd|[t]hunar|[t]umblerd|" +
                "[s]tartlxqt|[m]ate-session|[o]penbox-session|[s]tartplasma-x11|" +
                "[c]innamon-session|[l]ight-locker|[x]screensaver' 2>/dev/null || true",
            timeoutMs,
        )

    private fun cleanupDisplayFiles(): Boolean {
        val script = buildString {
            append("rm -f ")
            append(quote(paths.xSocket.absolutePath)).append(' ')
            append(quote(paths.xLock.absolutePath)).append(' ')
            append(quote(paths.xPidFile.absolutePath)).append(' ')
            append(quote(paths.desktopPidFile.absolutePath)).append(' ')
            append(quote("/tmp/.X${NATIVEDESK_DISPLAY_NUMBER}-lock")).append(' ')
            append(quote("/tmp/.X11-unix/X$NATIVEDESK_DISPLAY_NUMBER"))
            append(" 2>/dev/null || true")
        }
        return run(script, 5_000).succeeded
    }

    private fun startDesktop(): Boolean {
        if (starter != null) {
            return starter.startXServer() && starter.startDesktopSession()
        }
        if (!paths.tx11start.isFile) return false
        val command = buildString {
            append("NATIVEDESK_NO_ACTIVITY=1 nohup ")
            append(quote(paths.tx11start.absolutePath))
            append(" >/dev/null 2>&1 & i=0; ")
            append("while [ \"\$i\" -lt 200 ]; do ")
            append("if [ -S ").append(quote(paths.xSocket.absolutePath)).append(" ] && ")
            append("[ -f ").append(quote(paths.desktopPidFile.absolutePath)).append(" ] && ")
            append("kill -0 \"\$(cat ").append(quote(paths.desktopPidFile.absolutePath)).append(" 2>/dev/null)\" 2>/dev/null; ")
            append("then exit 0; fi; i=\$((i + 1)); sleep 0.1; done; exit 1")
        }
        return run(command, 25_000).succeeded
    }

    private fun switchToSoftware(): Boolean {
        softwareRendering.setSoftware(true)
        log("software rendering remembered")
        return restartX()
    }

    private fun restartAudioAndKeyring(): Boolean {
        val runtime = paths.runtimeDir.absolutePath
        val bus = "$runtime/bus"
        val script = "mkdir -p " + quote(runtime) + " " + quote("$runtime/pulse") + " " +
            quote("$runtime/keyring") + " 2>/dev/null || true; " +
            "chmod 700 " + quote(runtime) + " " + quote("$runtime/keyring") + " 2>/dev/null || true; " +
            "if [ ! -S " + quote(bus) + " ]; then " +
            "dbus-daemon --session --fork --address=unix:path=$bus >/dev/null 2>&1 || true; fi; " +
            "pulseaudio --kill >/dev/null 2>&1 || true; " +
            "env -u PULSE_SERVER pulseaudio --start --exit-idle-time=-1 >/dev/null 2>&1 || true; " +
            "if ! pgrep -f '[g]nome-keyring-daemon' >/dev/null 2>&1; then " +
            "eval \"\$(gnome-keyring-daemon --start --components=secrets 2>/dev/null)\" || true; fi; " +
            "pactl info >/dev/null 2>&1 && pgrep -f '[g]nome-keyring-daemon' >/dev/null 2>&1"
        return run(script, 12_000).succeeded
    }

    private fun repairPackages(): Boolean {
        val configure = run("DEBIAN_FRONTEND=noninteractive dpkg --configure -a", 60_000)
        val fix = run(
            "DEBIAN_FRONTEND=noninteractive apt-get -y -o Dpkg::Options::=--force-confold --fix-broken install",
            10 * 60_000,
        )
        // A failed earlier setup can leave the audio/keyring binaries absent.
        // Install them explicitly instead of relying on the setup script.
        run("DEBIAN_FRONTEND=noninteractive apt-get update", 5 * 60_000)
        val install = run(
            "DEBIAN_FRONTEND=noninteractive apt-get -y -o Dpkg::Options::=--force-confold " +
                "install pulseaudio dbus gnome-keyring",
            10 * 60_000,
        )
        val audio = restartAudioAndKeyring()
        // Resume any interrupted idempotent setup steps, but do not make a
        // successful package repair depend on an old setup request existing.
        missingSteps?.runMissingSteps()
        return configure.succeeded && fix.succeeded && install.succeeded && audio
    }

    private fun resetDesktopConfig(): Boolean {
        val script = "for d in \"\$HOME/.config/xfce4\" \"\$HOME/.config/xfce4-session\" " +
            "\"\$HOME/.config/autostart\" \"\$HOME/.local/share/xfce4\"; do " +
            "[ -e \"\$d\" ] && mv \"\$d\" \"\$d.nativedesk-reset-\$(date +%s)\"; done; true"
        val moved = run(script, 10_000).succeeded
        return moved && restartSession()
    }

    private fun run(script: String, timeoutMs: Long): CommandResult {
        val shell = if (paths.bash.isFile) paths.bash.absolutePath else "/system/bin/sh"
        val result = runner.run(listOf(shell, "-lc", script), paths.environment(), paths.home, timeoutMs)
        log("command exit=${result.exitCode} timeout=${result.timedOut}: ${script.take(160)}")
        return result
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
