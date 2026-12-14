package com.termux.app.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/** Validates a setup script before a service starts reading it. */
object SetupScriptCheck {
    fun validate(bash: File, script: File): String? {
        if (!bash.isFile) return "bash is missing"
        if (!script.isFile) return "script is missing"
        val process = try {
            ProcessBuilder(bash.absolutePath, "-n", script.absolutePath)
                .redirectErrorStream(true)
                .start()
        } catch (exception: Exception) {
            return "cannot run bash -n: ${exception.message}"
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return "bash -n timed out"
        }
        return if (process.exitValue() == 0) {
            null
        } else {
            output.trim().ifBlank { "bash -n failed with exit code ${process.exitValue()}" }
        }
    }
}
