package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NdX11ScriptTest {
    private val script: String = listOf(
        File("src/main/assets/nativedesk/nd-x11"),
        File("app/src/main/assets/nativedesk/nd-x11"),
    ).first { it.isFile }.readText()

    @Test
    fun launchesTheBundledLoaderDirectly() {
        assertTrue(script.contains("exec \"\$PREFIX/bin/termux-x11\" \"\$DISPLAY_NAME\""))
        assertTrue(script.contains("CLASSPATH=\"\$APK\""))
        assertTrue(script.contains("ND_X11_NATIVE_DIR"))
        assertTrue(script.contains("ND_X11_LOG"))
        assertFalse(script.contains("com.termux.x11.CmdEntryPoint"))
    }

    @Test
    fun preparesTheEnvironmentTheNativeEntryPointNeeds() {
        assertTrue(script.contains("unset LD_PRELOAD"))
        assertTrue(script.contains("XKB_CONFIG_ROOT"))
        assertTrue(script.contains(".X11-unix"))
        assertTrue(script.contains("chmod 1777"))
    }
}
