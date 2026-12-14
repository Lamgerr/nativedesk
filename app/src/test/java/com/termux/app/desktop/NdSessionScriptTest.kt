package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NdSessionScriptTest {
    private val script: String = listOf(
        File("src/main/assets/nativedesk/nd-session"),
        File("app/src/main/assets/nativedesk/nd-session"),
    ).first { it.isFile }.readText()

    @Test
    fun oneScriptOwnsTheProcessGroup() {
        assertTrue(script.contains("setsid"))
        assertTrue(script.contains("kill -TERM -\"\$g\""))
        assertTrue(script.contains("PGIDFILE"))
        assertFalse(script.contains("CmdEntryPoint"))
        assertTrue(script.contains("\"\$PREFIX/bin/termux-x11\""))
    }

    @Test
    fun staleSocketAndLockAreRemovedBeforeStarting() {
        assertTrue(script.contains("rm -f \"\$SOCKET\""))
        assertTrue(script.contains(".X0-lock"))
        assertTrue(script.contains("/tmp/.X11-unix/X0"))
    }

    @Test
    fun answeringXServerRepairsAStalePidfileInsteadOfStartingASecondServer() {
        assertTrue(script.contains("x_discover_pid"))
        assertTrue(script.contains("x_repair_pidfile"))
        assertTrue(script.contains("if x_answering; then"))
        assertTrue(script.contains("reusing it"))
    }

    @Test
    fun audioAndKeyringStartAfterTheFirstFrame() {
        assertTrue(script.contains("post-frame"))
        assertTrue(script.contains("pulseaudio --start"))
        assertTrue(script.contains("gnome-keyring-daemon"))
    }

    @Test
    fun oldMultiInstanceLaunchersAreGone() {
        assertFalse(script.contains("tx11start"))
        assertFalse(script.contains("nativedesk-session \"$@\""))
        assertFalse(script.contains("NATIVEDESK_SESSION_ONLY"))
        assertFalse(script.contains("NATIVEDESK_X_ONLY"))
    }
}
