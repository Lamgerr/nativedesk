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

    private fun simulationOutput(): CommandResult = CommandResult(
        0,
        stdout = "Need to get 454 MB of archives.\n" +
            "After this operation, 2,244 MB of additional disk space will be used.\n",
    )

    @Test
    fun preflightStopsBeforeDownloadWhenSpaceIsTooLow() {
        val f = fixture(free = 2L * 1024 * 1024 * 1024) { command ->
            if (command.contains("-s")) simulationOutput() else CommandResult(0)
        }

        val result = f.installer.preflight(listOf(AptBatch("base", listOf("xfce4", "pulseaudio"))))

        assertFalse(result.ok)
        assertTrue(result.message.contains("Need"))
        assertTrue(result.message.contains("have"))
        assertTrue(result.diskBytes > 2_000_000_000L)
        assertTrue(result.downloadBytes > 400_000_000L)
        assertTrue(f.runner.calls.none { call -> call.command.contains("install") && !call.command.contains("-s") })
    }

    @Test
    fun preflightPassesWithEnoughSpace() {
        val f = fixture(free = 8L * 1024 * 1024 * 1024) { command ->
            if (command.contains("-s")) simulationOutput() else CommandResult(0)
        }

        assertTrue(f.installer.preflight(listOf(AptBatch("base", listOf("xfce4")))).ok)
    }

    @Test
    fun failedBatchRepairsThenRetries() {
        var installAttempts = 0
        val f = fixture { command ->
            when {
                command.contains(" --configure ") -> CommandResult(0)
                command.contains(" -f install ") -> CommandResult(0)
                command.contains(" clean") -> CommandResult(0)
                command.contains(" install ") -> {
                    installAttempts++
                    if (installAttempts == 1) {
                        CommandResult(100, stderr = "E: Sub-process dpkg returned an error code (1)")
                    } else {
                        CommandResult(0)
                    }
                }
                else -> CommandResult(0)
            }
        }

        val result = f.installer.install(listOf(AptBatch("base", listOf("xfce4"))))

        assertTrue(result.ok)
        assertEquals(2, installAttempts)
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        val repair = commands.indexOfFirst { it.contains("dpkg") }
        val fix = commands.indexOfFirst { it.contains("-f install") }
        val retry = commands.indexOfLast { it.contains("install") }
        assertTrue(repair >= 0)
        assertTrue(fix > repair)
        assertTrue(retry > fix)
    }

    @Test
    fun failedRepairPreventsRetry() {
        var installAttempts = 0
        val f = fixture { command ->
            when {
                command.contains(" --configure ") -> CommandResult(1, stderr = "dpkg: unrecoverable error")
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
        assertTrue(result.message.contains("E: Sub-process dpkg returned an error code"))
        assertTrue(result.message.contains("term.log"))
        assertTrue(result.message.contains("term-line-40"))
        assertTrue(result.message.contains("term-line-11"))
        assertFalse(result.message.contains("term-line-10"))
        assertFalse(result.message.trim() == "exit 100")
    }

    @Test
    fun cleanRunsAfterEachSuccessfulBatch() {
        val f = fixture { command ->
            if (command.contains("-s")) simulationOutput() else CommandResult(0)
        }

        assertTrue(f.installer.install(listOf(AptBatch("base", listOf("bash")), AptBatch("desktop", listOf("xfce4")))).ok)
        assertEquals(2, f.runner.calls.count { it.command.joinToString(" ").contains("clean") })
    }
}
