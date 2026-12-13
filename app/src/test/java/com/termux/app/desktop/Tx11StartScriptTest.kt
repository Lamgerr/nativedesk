package com.termux.app.desktop

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Tx11StartScriptTest {
    private val script: String = listOf(
        File("src/main/assets/nativedesk/tx11start"),
        File("app/src/main/assets/nativedesk/tx11start"),
    ).first { it.isFile }.readText()

    @Test
    fun virglIsOnlySelectedWhenItsServerExists() {
        val virgl = script.substringAfter("virgl_angle|virgl|virgl_angle_gl|virgl_gl)")
            .substringBefore("virgl_vulkan|virgl_angle_vulkan)")
        val guard = virgl.indexOf("command -v virgl_test_server_android")
        val virpipe = virgl.indexOf("GALLIUM_DRIVER=virpipe")
        assertTrue("virgl must check for its server", guard >= 0)
        assertTrue("virgl server must be checked before virpipe is selected", guard < virpipe)
        assertTrue(virgl.contains("LIBGL_ALWAYS_SOFTWARE=1"))
    }

    @Test
    fun sessionStartsTheFileManagerDaemonTheHealthCheckExpects() {
        assertTrue(script.contains("thunar --daemon"))
    }

    @Test
    fun xOnlyDoesNotHoldTheLauncherLockNeededByTheSession() {
        val xOnly = script.substringAfter("if [ \"${'$'}{NATIVEDESK_X_ONLY:-0}\" = 1 ]")
            .substringBefore("PIDFILE=")
        assertTrue(xOnly.contains("LOCKDIR=\"\""))
        assertTrue(xOnly.contains("else"))
    }

    @Test
    fun sessionOnlyRefusesToCreateASecondXServer() {
        assertTrue(script.contains("NATIVEDESK_SESSION_ONLY"))
        assertTrue(script.contains("server_alive") || script.contains("X_PIDFILE"))
    }

    @Test
    fun helperScriptsExistAndDelegateToTheOneLauncher() {
        val root = listOf(File("src/main/assets/nativedesk"), File("app/src/main/assets/nativedesk"))
            .first { it.isDirectory }
        assertTrue(File(root, "nativedesk-x11").readText().contains("NATIVEDESK_X_ONLY=1"))
        assertTrue(File(root, "nativedesk-session").readText().contains("NATIVEDESK_SESSION_ONLY=1"))
    }
}
