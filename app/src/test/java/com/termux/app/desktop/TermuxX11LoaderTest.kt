package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TermuxX11LoaderTest {
    private fun paths(): Pair<DesktopPaths, File> {
        val root = Files.createTempDirectory("nativedesk-loader").toFile()
        val paths = DesktopPaths(File(root, "home"), File(root, "usr"))
        paths.termuxX11.parentFile.mkdirs()
        return paths to root
    }

    @Test
    fun missingLoaderNeedsInstall() {
        val (paths, root) = paths()
        try {
            assertTrue(TermuxX11Loader.needsInstall(paths, FakeCommandRunner(), "abc"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun matchingCommitDoesNotReinstall() {
        val (paths, root) = paths()
        try {
            paths.termuxX11.writeText("#!/bin/sh\necho abc\n")
            assertTrue(paths.termuxX11.setExecutable(true))
            val runner = FakeCommandRunner(handler = { _, _ -> CommandResult(0, "abc\n") })
            assertFalse(TermuxX11Loader.needsInstall(paths, runner, "abc"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun staleOrUnreadableCommitReinstalls() {
        val (paths, root) = paths()
        try {
            paths.termuxX11.writeText("#!/bin/sh\necho old\n")
            assertTrue(paths.termuxX11.setExecutable(true))
            val stale = FakeCommandRunner(handler = { _, _ -> CommandResult(0, "old\n") })
            assertTrue(TermuxX11Loader.needsInstall(paths, stale, "new"))
            val broken = FakeCommandRunner(handler = { _, _ -> CommandResult(1, stderr = "not a loader") })
            assertTrue(TermuxX11Loader.needsInstall(paths, broken, "new"))
        } finally {
            root.deleteRecursively()
        }
    }
}
