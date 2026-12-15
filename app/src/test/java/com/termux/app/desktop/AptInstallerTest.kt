package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AptInstallerTest {
    private data class Fixture(
        val paths: DesktopPaths,
        val runner: FakeCommandRunner,
        val installer: AptInstaller,
    )

    private fun fixture(
        free: Long = 8L * 1024 * 1024 * 1024,
        handler: (String) -> CommandResult,
    ): Fixture {
        val root = Files.createTempDirectory("nativedesk-apt").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()
        paths.aptTermLog.parentFile.mkdirs()
        val runner = FakeCommandRunner(handler = { command, _ -> handler(command.joinToString(" ")) })
        val installer = AptInstaller(
            paths = paths,
            runner = runner,
            freeBytes = { free },
        )
        return Fixture(paths, runner, installer)
    }

    private fun dryRunWithoutSizes(): CommandResult = CommandResult(
        0,
        stdout = "Inst xfce4 (4.20.0)\nConf xfce4 (4.20.0)\n",
    )

    @Test
    fun preflightStopsWithClearMessageWhenFreeSpaceIsBelowFiveGb() {
        val f = fixture(free = 2L * 1024 * 1024 * 1024) { CommandResult(0) }

        val result = f.installer.preflight(listOf(AptBatch("base", listOf("xfce4", "pulseaudio"))))

        assertFalse(result.ok)
        assertTrue(result.message.contains("Need 5 GB free"))
        assertTrue(result.message.contains("have 2.0 GB"))
        assertTrue(f.runner.calls.isEmpty())
    }

    @Test
    fun preflightContinuesWhenDryRunHasNoSizeLines() {
        val f = fixture(free = 8L * 1024 * 1024 * 1024) { command ->
            if (command.contains(" -s ")) dryRunWithoutSizes() else CommandResult(0)
        }

        val result = f.installer.preflight(listOf(AptBatch("base", listOf("xfce4"))))

        assertTrue(result.ok)
        assertTrue(result.message.contains("Need 5 GB free"))
    }

    @Test
    fun preflightRepairsBrokenInstalledPackagesThenRetries() {
        var simulations = 0
        val f = fixture { command ->
            when {
                command.contains(" -s ") -> {
                    simulations++
                    if (simulations == 1) {
                        CommandResult(
                            100,
                            stderr = "samba : Depends: krb5 but it is not installable\n" +
                                "E: Unable to correct problems, you have held broken packages.",
                        )
                    } else {
                        dryRunWithoutSizes()
                    }
                }
                command.contains(" --configure ") -> CommandResult(0)
                command.contains(" -f install ") -> CommandResult(0)
                else -> CommandResult(0)
            }
        }

        val result = f.installer.preflight(listOf(AptBatch("desktop", listOf("cinnamon"))))

        assertTrue(result.ok)
        assertEquals(2, simulations)
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        assertTrue(commands.any { it.contains(" --configure ") })
        assertTrue(commands.any { it.contains(" -f install ") })
    }

    @Test
    fun preflightRemovesAnUnrelatedPackageWithUnavailableDependencies() {
        var simulations = 0
        val f = fixture { command ->
            when {
                command.contains(" -s ") -> {
                    simulations++
                    if (simulations < 3) {
                        CommandResult(
                            100,
                            stderr = "samba : Depends: krb5 but it is not installable\n" +
                                "E: Unable to correct problems, you have held broken packages.",
                        )
                    } else {
                        dryRunWithoutSizes()
                    }
                }
                command.contains(" --configure ") -> CommandResult(0)
                command.contains(" -f install ") -> CommandResult(0)
                command.contains(" remove ") -> CommandResult(0)
                else -> CommandResult(0)
            }
        }

        val result = f.installer.preflight(listOf(AptBatch("desktop", listOf("cinnamon"))))

        assertTrue(result.ok)
        assertEquals(3, simulations)
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        assertTrue(commands.any { it.contains(" remove -y --no-install-recommends samba") })
    }

    @Test
    fun preflightNeverRemovesARequestedPackage() {
        val f = fixture { command ->
            if (command.contains(" -s ")) {
                CommandResult(
                    100,
                    stderr = "cinnamon : Depends: krb5 but it is not installable\n" +
                        "E: Unable to correct problems, you have held broken packages.",
                )
            } else {
                CommandResult(0)
            }
        }

        val result = f.installer.preflight(listOf(AptBatch("desktop", listOf("cinnamon"))))

        assertFalse(result.ok)
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        assertTrue(commands.none { it.contains(" remove ") })
    }

    @Test
    fun preflightSkipsOptionalPackagesWhoseDependenciesAreUnavailable() {
        var sambaRemoved = false
        val f = fixture { command ->
            when {
                command.contains(" -s ") -> when {
                    !sambaRemoved -> CommandResult(
                        100,
                        stderr = "samba : Depends: krb5 but it is not installable\n" +
                            "E: Unable to correct problems, you have held broken packages.",
                    )
                    command.contains("code-oss") -> CommandResult(
                        100,
                        stderr = "electron43 : Depends: krb5 but it is not installable\n" +
                            "E: Unable to correct problems, you have held broken packages.",
                    )
                    else -> dryRunWithoutSizes()
                }
                command.contains(" remove ") -> {
                    sambaRemoved = true
                    CommandResult(0)
                }
                else -> CommandResult(0)
            }
        }
        val batches = listOf(
            AptBatch("base", listOf("xfce4")),
            AptBatch("extras", listOf("code-oss", "firefox", "vlc")),
        )

        val result = f.installer.preflight(batches)

        assertTrue(result.ok)
        assertEquals(
            listOf("firefox", "vlc"),
            result.batches?.first { it.name == "extras" }?.packages,
        )
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        assertTrue(commands.any { it.contains(" remove -y --no-install-recommends samba") })
    }

    @Test
    fun preflightDoesNotRepairWhenThePackageNameIsUnknown() {
        val f = fixture { command ->
            if (command.contains(" -s ")) {
                CommandResult(100, stderr = "E: Unable to locate package does-not-exist")
            } else {
                CommandResult(0)
            }
        }

        val result = f.installer.preflight(listOf(AptBatch("desktop", listOf("does-not-exist"))))

        assertFalse(result.ok)
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        assertTrue(commands.none { it.contains(" --configure ") })
        assertTrue(commands.none { it.contains(" -f install ") })
    }

    @Test
    fun cannotLocateSymbolUpgradesThenRetriesOnce() {
        var installAttempts = 0
        val f = fixture { command ->
            when {
                command.contains("full-upgrade") -> CommandResult(0)
                command.contains(" --configure ") -> CommandResult(0)
                command.contains(" -f install ") -> CommandResult(0)
                command.contains(" clean") -> CommandResult(0)
                command.contains(" install ") -> {
                    installAttempts++
                    if (installAttempts == 1) {
                        CommandResult(
                            1,
                            stderr = "CANNOT LINK EXECUTABLE ffmpeg: cannot locate symbol " +
                                "_ZNSt6__ndk113__hash_memoryEPKvm referenced by libglslang.so",
                        )
                    } else {
                        CommandResult(0)
                    }
                }
                else -> CommandResult(0)
            }
        }

        val result = f.installer.install(listOf(AptBatch("extras", listOf("ffmpeg", "zen-browser"))))

        assertTrue(result.ok)
        assertEquals(2, installAttempts)
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        val upgrade = commands.indexOfFirst { it.contains("full-upgrade") }
        val repair = commands.indexOfFirst { it.contains("dpkg") }
        val retry = commands.indexOfLast { it.contains(" install ") }
        assertTrue(upgrade >= 0)
        assertTrue(repair > upgrade)
        assertTrue(retry > repair)
    }

    @Test
    fun ordinaryFailureShowsTheRealErrorWithoutUpgradeOrRetry() {
        var installAttempts = 0
        val f = fixture { command ->
            when {
                command.contains(" install ") -> {
                    installAttempts++
                    CommandResult(100, stderr = "E: Sub-process dpkg returned an error code (1)")
                }
                else -> CommandResult(0)
            }
        }

        val result = f.installer.install(listOf(AptBatch("base", listOf("xfce4"))))

        assertFalse(result.ok)
        assertEquals(1, installAttempts)
        assertTrue(f.runner.calls.none { it.command.joinToString(" ").contains("full-upgrade") })
        assertTrue("message=${result.message}", result.message.contains("exit 100"))
    }

    @Test
    fun failedRepairPreventsRetryAfterLinkerError() {
        var installAttempts = 0
        val f = fixture { command ->
            when {
                command.contains("full-upgrade") -> CommandResult(0)
                command.contains(" --configure ") -> CommandResult(1, stderr = "dpkg: unrecoverable error")
                command.contains(" install ") -> {
                    installAttempts++
                    CommandResult(1, stderr = "CANNOT LINK EXECUTABLE ffmpeg: cannot locate symbol _ZNSt6")
                }
                else -> CommandResult(0)
            }
        }

        val result = f.installer.install(listOf(AptBatch("extras", listOf("ffmpeg"))))

        assertFalse(result.ok)
        assertEquals(1, installAttempts)
        assertTrue(f.runner.calls.any { it.command.joinToString(" ").contains("full-upgrade") })
        assertTrue(f.runner.calls.none { it.command.joinToString(" ").contains(" -f install ") })
    }

    @Test
    fun failureMessageIncludesLastThirtyTermLogLines() {
        val f = fixture { command ->
            when {
                command.contains("dpkg") -> CommandResult(1, stderr = "dpkg: error")
                command.contains("install") -> CommandResult(
                    100,
                    stderr = "E: Sub-process dpkg returned an error code (1)",
                )
                else -> CommandResult(0)
            }
        }
        f.paths.aptTermLog.writeText((1..40).joinToString("\n") { "term-line-$it" } + "\n")

        val result = f.installer.install(listOf(AptBatch("base", listOf("xfce4"))))

        assertFalse(result.ok)
        assertTrue(result.message.contains("Failing command:"))
        assertTrue(result.message.contains("exit 100"))
        assertTrue(result.message.contains("term.log"))
        assertTrue(result.message.contains("term-line-40"))
        assertTrue(result.message.contains("term-line-11"))
        assertFalse(result.message.contains("term-line-10"))
        assertFalse(result.message.trim() == "exit 100")
    }

    @Test
    fun fullUpgradeFailureIncludesTheCommandAndTermLogTail() {
        val f = fixture { command ->
            if (command.contains("full-upgrade")) CommandResult(100, stderr = "E: full upgrade failed") else CommandResult(0)
        }
        f.paths.aptTermLog.writeText((1..40).joinToString("\n") { "upgrade-line-$it" } + "\n")

        val result = f.installer.fullUpgrade()

        assertFalse(result.succeeded)
        assertTrue(result.stderr.contains("Failing command:"))
        assertTrue(result.stderr.contains("full-upgrade"))
        assertTrue(result.stderr.contains("upgrade-line-40"))
        assertTrue(result.stderr.contains("upgrade-line-11"))
        assertFalse(result.stderr.contains("upgrade-line-10"))
    }

    @Test
    fun cleanRunsAfterEachSuccessfulBatch() {
        val f = fixture { CommandResult(0) }

        assertTrue(f.installer.install(listOf(AptBatch("base", listOf("bash")), AptBatch("desktop", listOf("xfce4")))).ok)
        assertEquals(2, f.runner.calls.count { it.command.joinToString(" ").contains("clean") })
    }
}
