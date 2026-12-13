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
    val displayMismatchFile: File get() = File(stateDir, "display-mismatch")
    val healthFile: File get() = File(stateDir, "health.json")
    val surfaceFile: File get() = File(stateDir, "surface.json")
    val installLockFile: File get() = File(stateDir, "install.lock")
    val setupRequestFile: File get() = File(stateDir, "setup-request.json")
    val setupLog: File get() = File(stateDir, "setup.log")
    val desktopLog: File get() = File(stateDir, "desktop.log")
    val x11Log: File get() = File(logsDir, "x11.log")
    val sessionLog: File get() = File(logsDir, "session.log")
    val terminalLog: File get() = File(logsDir, "terminal.log")
    val x11Exit: File get() = File(stateDir, "x11.exit")
    val sessionExit: File get() = File(stateDir, "session.exit")
    val anrLog: File get() = File(logsDir, "anr.txt")
    val healthLog: File get() = File(stateDir, "health.log")
    val autostartEnabled: File get() = File(stateDir, "autostart.enabled")
    /** Set only after the user explicitly opens the desktop; used to restore it after a process kill. */
    val desktopRequested: File get() = File(stateDir, "desktop.requested")
    val autostartDir: File get() = File(stateDir, "autostart.d")
    val renderingMode: File get() = File(stateDir, "rendering.mode")
    val safeModeFile: File get() = File(stateDir, "safe.mode")
    val setupScript: File get() = File(stateDir, "setup-nativedesk.sh")
    val profile: File get() = File(stateDir, "nativedesk-minimal.conf")
    val packages: File get() = File(stateDir, "packages.list")
    val provisionedMarker: File get() = File(home, ".nativedesk-provisioned")

    val prefixBin: File get() = File(prefix, "bin")
    val bash: File get() = File(prefixBin, "bash")
    val apt: File get() = File(prefixBin, "apt")
    val dpkg: File get() = File(prefixBin, "dpkg")
    val xServer: File get() = File(prefixBin, "termux-x11")
    val tx11start: File get() = File(prefixBin, "tx11start")
    val x11Launcher: File get() = File(prefixBin, "nativedesk-x11")
    val sessionLauncher: File get() = File(prefixBin, "nativedesk-session")
    val healthScript: File get() = File(prefixBin, "nativedesk-health.sh")

    val tmpDir: File get() = File(prefix, "tmp")
    /** Private XDG runtime dir; dbus refuses a world-writable directory. */
    val runtimeDir: File get() = File(home, ".cache/nativedesk-runtime")
    val xSocket: File get() = File(tmpDir, ".X11-unix/X$NATIVEDESK_DISPLAY_NUMBER")
    val xLock: File get() = File(tmpDir, ".X$NATIVEDESK_DISPLAY_NUMBER-lock")
    val xPidFile: File get() = File(tmpDir, "nativedesk-x11.pid")
    val desktopPidFile: File get() = File(tmpDir, "nativedesk-desktop.pid")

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
        put("XAUTHORITY", File(home, ".Xauthority").absolutePath)
        put("XDG_RUNTIME_DIR", runtimeDir.absolutePath)
        put("DBUS_SESSION_BUS_ADDRESS", "unix:path=${runtimeDir.absolutePath}/bus")
        put("PULSE_SERVER", "unix:${runtimeDir.absolutePath}/pulse/native")
        putAll(extra)
    }
}
