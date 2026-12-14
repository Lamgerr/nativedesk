package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class ScriptLintTest {
    private fun asset(name: String): File = listOf(
        File("src/main/assets/nativedesk/$name"),
        File("app/src/main/assets/nativedesk/$name"),
    ).first { it.isFile }

    private fun run(command: List<String>): Int {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        process.inputStream.readBytes()
        return if (process.waitFor(30, TimeUnit.SECONDS)) process.exitValue() else {
            process.destroyForcibly()
            -1
        }
    }

    @Test
    fun ndSessionParsesWithBash() {
        assertEquals(0, run(listOf("bash", "-n", asset("nd-session").absolutePath)))
    }

    @Test
    fun setupScriptParsesWithBash() {
        assertEquals(0, run(listOf("bash", "-n", asset("setup-termux-desktop-nativedesk").absolutePath)))
    }

    @Test
    fun compatibilityLaunchersParseWithBash() {
        assertEquals(0, run(listOf("bash", "-n", asset("tx11start").absolutePath)))
        assertEquals(0, run(listOf("bash", "-n", asset("tx11stop").absolutePath)))
    }

    @Test
    fun ndSessionPassesShellcheckWhenInstalled() {
        val shellcheck = ProcessBuilder("sh", "-c", "command -v shellcheck").start()
        val available = shellcheck.waitFor(5, TimeUnit.SECONDS) && shellcheck.exitValue() == 0
        assumeTrue("shellcheck is not installed", available)
        assertEquals(0, run(listOf("shellcheck", "-S", "warning", asset("nd-session").absolutePath)))
    }
}
