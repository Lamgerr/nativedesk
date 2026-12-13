package com.termux.app

import com.termux.app.desktop.CommandRunner
import com.termux.app.desktop.DesktopLog
import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.RunningProcess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class TerminalStrategy { KITTY, NATIVE }

data class TerminalLaunch(val strategy: TerminalStrategy, val message: String = "")

/** The only code that starts a terminal. */
class TerminalLauncher(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val renderer: () -> String = { "hardware" },
) {
    private val mutex = Mutex()
    private var kitty: RunningProcess? = null
    private var kittyUnavailableFor: String? = null

    suspend fun open(
        ensureRunning: suspend () -> Boolean,
        onKittyReady: () -> Unit,
    ): TerminalLaunch = mutex.withLock {
        if (!ensureRunning()) {
            return@withLock TerminalLaunch(TerminalStrategy.NATIVE, "Desktop is unavailable; using the built-in terminal.")
        }
        val mode = renderer()
        if (kittyUnavailableFor == mode) {
            return@withLock TerminalLaunch(TerminalStrategy.NATIVE, "Kitty is unavailable with this renderer; using the built-in terminal.")
        }
        val active = kitty
        if (active != null && active.exitCode() == null) {
            onKittyReady()
            return@withLock TerminalLaunch(TerminalStrategy.KITTY)
        }
        val process = runner.start(listOf(paths.kitty.absolutePath, "--single-instance"), paths.environment(), paths.home)
            ?: return@withLock TerminalLaunch(TerminalStrategy.NATIVE, "Kitty is not installed; using the built-in terminal.")
        kitty = process
        if (!process.waitFor(3_000)) {
            onKittyReady()
            return@withLock TerminalLaunch(TerminalStrategy.KITTY)
        }
        val code = process.exitCode()
        if (code == 0) {
            onKittyReady()
            return@withLock TerminalLaunch(TerminalStrategy.KITTY)
        }
        val tail = process.stderrTail().ifBlank { "no stderr" }
        DesktopLog.append(paths.kittyLog, "kitty exit=$code\n$tail")
        kittyUnavailableFor = mode
        process.destroy()
        TerminalLaunch(TerminalStrategy.NATIVE, "Kitty could not start; using the built-in terminal.")
    }

    fun reset() {
        kitty = null
        kittyUnavailableFor = null
    }
}
