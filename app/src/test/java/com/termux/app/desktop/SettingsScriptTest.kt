package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class SettingsScriptTest {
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
    fun pythonScriptCompiles() {
        val python = ProcessBuilder("sh", "-c", "command -v python3").start()
        val available = python.waitFor(5, TimeUnit.SECONDS) && python.exitValue() == 0
        assumeTrue("python3 is not installed", available)
        val script = asset("nativedesk-settings.py").absolutePath
        assertEquals(0, run(listOf("python3", "-c", "import sys; compile(open(sys.argv[1]).read(), sys.argv[1], 'exec')", script)))
    }

    @Test
    fun wrapperExportsAppEnvLogsBothStreamsAndShowsErrors() {
        val text = asset("nativedesk-settings-wrapper").readText()
        assertTrue(text.contains("set -a"))
        assertTrue(text.contains("set +a"))
        assertTrue(text.contains(">>\"\$log\" 2>&1"))
        assertTrue(text.contains("zenity --error"))
        assertTrue(text.contains("exit \"\$rc\""))
    }

    @Test
    fun desktopEntryDoesNotDependOnTheSessionPath() {
        val setup = asset("setup-termux-desktop-nativedesk").readText()
        assertTrue(setup.contains("Exec=/data/data/com.termux/files/usr/bin/nativedesk-settings"))
        assertTrue(setup.contains("TryExec=/data/data/com.termux/files/usr/bin/nativedesk-settings"))
    }
}
