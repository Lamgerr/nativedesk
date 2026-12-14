package com.termux.app.desktop

import java.io.File

/**
 * Runs scripts in ~/.nativedesk/autostart.d headlessly in the Termux prefix.
 * It never opens an Android activity, so it is safe after setup and at boot.
 */
class AutostartRunner(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val log: (String) -> Unit = {},
) {
    fun runAll(): Int {
        if (!paths.installComplete.isFile) {
            log("setup incomplete: autostart skipped")
            return 0
        }
        if (paths.safeModeFile.isFile) {
            log("safe mode: autostart skipped")
            return 0
        }
        if (!paths.autostartEnabled.isFile) {
            log("autostart disabled")
            return 0
        }
        val scripts = paths.autostartDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".sh") }
            ?.sortedBy { it.name }
            ?: emptyList()
        if (scripts.isEmpty()) {
            log("no autostart scripts")
            return 0
        }
        var failures = 0
        for (script in scripts) {
            val shell = if (paths.bash.isFile) paths.bash.absolutePath else "/system/bin/sh"
            val result = runner.run(
                listOf(shell, "-lc", "bash " + quote(script.absolutePath)),
                paths.environment(),
                paths.home,
                120_000L,
            )
            if (!result.succeeded) failures++
            log("autostart ${script.name}: exit=${result.exitCode} timeout=${result.timedOut}")
        }
        return failures
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
