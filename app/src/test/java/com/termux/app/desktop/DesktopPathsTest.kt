package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class DesktopPathsTest {
    @Test
    fun environmentUsesTheTermuxRuntimeDirectory() {
        val root = Files.createTempDirectory("nativedesk-paths").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()

        val environment = paths.environment()

        assertEquals(paths.runtimeDir.absolutePath, environment["XDG_RUNTIME_DIR"])
        assertEquals(paths.tmpDir.absolutePath, environment["TMPDIR"])
        assertEquals(environment["TMPDIR"], environment["XDG_RUNTIME_DIR"])
        assertNull("PulseAudio must use its local socket, not PULSE_SERVER=auto", environment["PULSE_SERVER"])
    }
}
