package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class HealthScriptTest {
    private fun asset(): File = listOf(
        File("src/main/assets/nativedesk/nativedesk-health.sh"),
        File("app/src/main/assets/nativedesk/nativedesk-health.sh"),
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
    fun parsesWithBash() {
        assertEquals(0, run(listOf("bash", "-n", asset().absolutePath)))
    }

    @Test
    fun declaresTheExitCodeContractAndOneJsonObject() {
        val text = asset().readText()
        assertTrue(text.contains("exit \"\$code\""))
        assertTrue(text.contains("\"status\":\"%s\""))
        assertTrue(text.contains("STATUS=2") || text.contains("DOWN=2"))
        assertTrue(text.contains("degraded"))
        assertTrue(text.contains("rendering"))
    }

    @Test
    fun optionalKdePolkitAgentIsNotAHealthFailure() {
        assertTrue(!asset().readText().contains("polkit-kde-authentication-agent-1"))
    }

    @Test
    fun passesShellcheckWhenInstalled() {
        val shellcheck = ProcessBuilder("sh", "-c", "command -v shellcheck").start()
        val available = shellcheck.waitFor(5, TimeUnit.SECONDS) && shellcheck.exitValue() == 0
        assumeTrue("shellcheck is not installed", available)
        assertEquals(0, run(listOf("shellcheck", "-S", "warning", asset().absolutePath)))
    }
}
