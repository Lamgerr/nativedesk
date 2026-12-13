package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.nio.file.Files

class DesktopPathsTest {
    @Test
    fun environmentUsesPrivateRuntimeDirectory() {
        val root = Files.createTempDirectory("nativedesk-paths").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()

        val environment = paths.environment()

        assertEquals(paths.runtimeDir.absolutePath, environment["XDG_RUNTIME_DIR"])
        assertEquals("unix:path=${paths.runtimeDir.absolutePath}/bus", environment["DBUS_SESSION_BUS_ADDRESS"])
        assertEquals(paths.tmpDir.absolutePath, environment["TMPDIR"])
        assertNotEquals(environment["TMPDIR"], environment["XDG_RUNTIME_DIR"])
    }
}
