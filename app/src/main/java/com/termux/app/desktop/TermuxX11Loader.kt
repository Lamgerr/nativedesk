package com.termux.app.desktop

import android.content.Context
import com.termux.app.NativeDeskProvisioner

/**
 * Installs and validates the merged X11 loader. The old companion package
 * shipped a prebuilt `termux-x11` that looks for `com.termux.x11`; this guard
 * replaces it with the loader built from this repository before every start.
 */
object TermuxX11Loader {
    const val ASSET_PATH = "nativedesk/termux-x11-loader"
    const val COMMIT_ARGUMENT = "--loader-commit"

    fun installedCommit(paths: DesktopPaths, runner: CommandRunner): String? {
        if (!paths.termuxX11.isFile || !paths.termuxX11.canExecute()) return null
        val result = runner.run(
            listOf(paths.termuxX11.absolutePath, COMMIT_ARGUMENT),
            paths.environment(),
            paths.home,
            3_000,
        )
        if (!result.succeeded) return null
        return result.stdout.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }
    }

    fun needsInstall(paths: DesktopPaths, runner: CommandRunner, expectedCommit: String): Boolean {
        if (!paths.termuxX11.isFile || !paths.termuxX11.canExecute()) return true
        val expected = expectedCommit.trim()
        if (expected.isEmpty()) return true
        return installedCommit(paths, runner) != expected
    }

    fun ensureInstalled(
        context: Context,
        paths: DesktopPaths,
        runner: CommandRunner,
        expectedCommit: String,
        log: (String) -> Unit = {},
    ): Boolean {
        val missing = !paths.termuxX11.isFile || !paths.termuxX11.canExecute()
        val stale = !missing && needsInstall(paths, runner, expectedCommit)
        if (!missing && !stale) return true
        log(if (stale) "termux-x11 loader commit differs; reinstalling bundled loader" else "termux-x11 loader is missing; installing bundled loader")
        if (!NativeDeskProvisioner.ensureX11Loader(context)) return false
        val installed = paths.termuxX11.isFile && paths.termuxX11.canExecute()
        if (!installed) log("bundled termux-x11 loader could not be installed")
        if (installed) paths.displayMismatchFile.delete()
        return installed
    }
}
