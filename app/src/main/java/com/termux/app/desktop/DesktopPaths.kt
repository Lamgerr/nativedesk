package com.termux.app.desktop

import java.io.File

/** NativeDesk uses exactly one X display. */
const val NATIVEDESK_DISPLAY_NUMBER = 0

/**
 * All files owned by NativeDesk, rooted at the Termux home and prefix.
 * Keeping this in one place prevents the app and the shell scripts from
 * disagreeing about socket, lock or state paths.
 */
data class DesktopPaths(val home: File, val prefix: File) {
    companion object {
        fun fromFilesDir(filesDir: File): DesktopPaths =
            DesktopPaths(File(filesDir, "home"), File(filesDir, "usr"))
    }

    val stateDir: File get() = File(home, ".nativedesk")
    val logsDir: File get() = File(stateDir, "logs")
    val stateFile: File get() = File(stateDir, "state.json")
    val appEnvFile: File get() = File(stateDir, "app.env")
    val installLockFile: File get() = File(stateDir, "install.lock")
    val setupRequestFile: File get() = File(stateDir, "setup-request.json")
    val setupLog: File get() = File(stateDir, "setup.log")
    val desktopLogFile: File get() = File(logsDir, "desktop.log")
    val terminalLog: File get() = File(logsDir, "terminal.log")
    val kittyLog: File get() = File(logsDir, "kitty.log")
    val autostartEnabled: File get() = File(stateDir, "autostart.enabled")
    /** Set only after the user explicitly opens the desktop; used to restore it after a process kill. */
    val desktopRequested: File get() = File(stateDir, "desktop.requested")
    val autostartDir: File get() = File(stateDir, "autostart.d")
    val renderingMode: File get() = File(stateDir, "rendering.mode")
    val safeModeFile: File get() = File(stateDir, "safe.mode")
    val healthFile: File get() = File(stateDir, "health.json")
    val displayMismatchFile: File get() = File(stateDir, "display-mismatch")
    val repairLockFile: File get() = File(stateDir, "repair.lock")
    val repairStateFile: File get() = File(stateDir, "repair-state.json")
    val setupScript: File get() = File(stateDir, "setup-nativedesk.sh")
    val aptPlanFile: File get() = File(stateDir, "apt-plan.txt")
    val profile: File get() = File(stateDir, "nativedesk-minimal.conf")
    val packages: File get() = File(stateDir, "packages.list")
    /** Written only by setup finalize; the desktop gate requires it. */
    val installComplete: File get() = File(stateDir, "install-complete")
    /** Side effects after the gate marker (shell startup, autostart) ran once. */
    val finalizeDone: File get() = File(stateDir, "finalize-complete")
    val provisionedMarker: File get() = File(home, ".nativedesk-provisioned")

    val prefixBin: File get() = File(prefix, "bin")
    val bash: File get() = File(prefixBin, "bash")
    val apt: File get() = File(prefixBin, "apt")
    val aptGet: File get() = File(prefixBin, "apt-get")
    val dpkg: File get() = File(prefixBin, "dpkg")
    val aptTermLog: File get() = File(prefix, "var/log/apt/term.log")
    val xServer: File get() = File(prefixBin, "nd-x11")
    val termuxX11: File get() = File(prefixBin, "termux-x11")
    val ndSession: File get() = File(prefixBin, "nd-session")
    val kitty: File get() = File(prefixBin, "kitty")
    val healthScript: File get() = File(prefixBin, "nativedesk-health.sh")

    val tmpDir: File get() = File(prefix, "tmp")
    /** The desktop session uses the Termux prefix tmp dir, mode 0700. */
    val runtimeDir: File get() = tmpDir
    val xSocket: File get() = File(tmpDir, ".X11-unix/X$NATIVEDESK_DISPLAY_NUMBER")
    val xLock: File get() = File(tmpDir, ".X$NATIVEDESK_DISPLAY_NUMBER-lock")
    val sessionPidFile: File get() = File(tmpDir, "nativedesk-session.pid")
    val sessionGroupFile: File get() = File(tmpDir, "nativedesk-session.pgid")
    val xPidFile: File get() = File(tmpDir, "nativedesk-x11.pid")

    val display: String get() = ":$NATIVEDESK_DISPLAY_NUMBER"

    fun ensureDirectories() {
        home.mkdirs()
        stateDir.mkdirs()
        logsDir.mkdirs()
        autostartDir.mkdirs()
        File(tmpDir, ".X11-unix").mkdirs()
        runtimeDir.mkdirs()
        runtimeDir.setReadable(true, true)
        runtimeDir.setWritable(true, true)
        runtimeDir.setExecutable(true, true)
        prefixBin.mkdirs()
    }

    /** Home may not exist before bootstrap; its parent is the same filesystem. */
    fun usableSpace(): Long {
        if (home.exists()) return home.usableSpace
        val parent = home.parentFile
        return if (parent != null && parent.exists()) parent.usableSpace else 0L
    }

    fun environment(extra: Map<String, String> = emptyMap()): Map<String, String> = buildMap {
        put("HOME", home.absolutePath)
        put("PREFIX", prefix.absolutePath)
        put("TMPDIR", tmpDir.absolutePath)
        put("PATH", "${prefixBin.absolutePath}:/system/bin:/system/xbin")
        put("DISPLAY", display)
        put("TERM", "xterm-256color")
        put("LANG", "C.UTF-8")
        put("LC_ALL", "C.UTF-8")
        put("XAUTHORITY", File(home, ".Xauthority").absolutePath)
        put("XDG_RUNTIME_DIR", runtimeDir.absolutePath)
        put("DEBIAN_FRONTEND", "noninteractive")
        put("APT_LISTCHANGES_FRONTEND", "none")
        putAll(extra)
    }
}
