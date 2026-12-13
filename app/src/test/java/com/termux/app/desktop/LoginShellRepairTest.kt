package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class LoginShellRepairTest {
    @Test
    fun replacesADoubledPrefixShellLink() {
        val root = Files.createTempDirectory("nativedesk-shell").toFile()
        val home = root.resolve("home").apply { mkdirs() }
        val prefixBin = root.resolve("usr/bin").apply { mkdirs() }
        val zsh = prefixBin.resolve("zsh").apply { writeText(""); setExecutable(true) }
        val termux = home.resolve(".termux").apply { mkdirs() }
        val link = termux.resolve("shell").toPath()
        Files.createSymbolicLink(link, java.nio.file.Paths.get(prefixBin.path + "//data/user/0/zsh"))

        assertTrue(LoginShellRepair.repair(home, prefixBin))
        assertEquals(zsh.toPath(), Files.readSymbolicLink(link))
    }

    @Test
    fun leavesAWorkingShellLinkAlone() {
        val root = Files.createTempDirectory("nativedesk-shell").toFile()
        val home = root.resolve("home").apply { mkdirs() }
        val prefixBin = root.resolve("usr/bin").apply { mkdirs() }
        val bash = prefixBin.resolve("bash").apply { writeText(""); setExecutable(true) }
        val termux = home.resolve(".termux").apply { mkdirs() }
        val link = termux.resolve("shell").toPath()
        Files.createSymbolicLink(link, bash.toPath())

        assertFalse(LoginShellRepair.repair(home, prefixBin))
        assertEquals(bash.toPath(), Files.readSymbolicLink(link))
    }

    @Test
    fun ignoresInstallsWithoutAShellLink() {
        val root = Files.createTempDirectory("nativedesk-shell").toFile()
        val home = root.resolve("home").apply { mkdirs() }
        val prefixBin = root.resolve("usr/bin").apply { mkdirs() }
        prefixBin.resolve("bash").apply { writeText(""); setExecutable(true) }

        assertFalse(LoginShellRepair.repair(home, prefixBin))
    }
}
