package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SetupEngineTest {
    private data class Fixture(
        val paths: DesktopPaths,
        val state: StateStore,
        val requests: SetupRequestStore,
        val runner: FakeCommandRunner,
        val engine: SetupEngine,
    )

    private fun fixture(
        free: Long = 10L * 1024 * 1024 * 1024,
        handler: ((List<String>, Map<String, String>) -> CommandResult)? = null,
    ): Fixture {
        val root = Files.createTempDirectory("nativedesk-setup").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()
        paths.bash.writeText("")
        val script = paths.stateDir.resolve("fake-setup.sh")
        script.writeText("#!/bin/sh\nexit 0\n")
        val state = StateStore(paths.stateFile)
        val requests = SetupRequestStore(paths.setupRequestFile)
        requests.write(SetupRequest(script.absolutePath))
        val runner = if (handler == null) FakeCommandRunner() else FakeCommandRunner(handler)
        val engine = SetupEngine(
            paths = paths,
            runner = runner,
            stateStore = state,
            lock = InstallLock(paths.installLockFile),
            requestStore = requests,
            autostart = AutostartRunner(paths, runner),
            freeBytes = { free },
            clock = { 1_000L },
        )
        return Fixture(paths, state, requests, runner, engine)
    }

    @Test
    fun freshSetupCompletesAndCreatesMarkersOnlyAtTheEnd() {
        val f = fixture()
        assertEquals(SetupResult.SUCCESS, f.engine.run(f.requests.read()!!))
        assertTrue(f.state.load().isComplete)
        assertTrue(f.paths.provisionedMarker.isFile)
        assertTrue(f.paths.installComplete.isFile)
        assertTrue(f.paths.autostartEnabled.isFile)
        assertEquals(SetupStep.FINALIZE, f.state.load().step)
        val stages = f.runner.environments().mapNotNull { it["NATIVEDESK_STAGE"] }
        assertEquals("the script runs once to plan packages and once to configure", listOf("check", "configure"), stages)
    }

    @Test
    fun setupRemovesDesktopShellHooksAndForcesAutostartOff() {
        val f = fixture()
        f.paths.home.resolve(".bashrc").writeText(
            "export PATH=\$PATH\n[ -z \"\$DISPLAY\" ] && tx11start\n",
        )
        assertEquals(SetupResult.SUCCESS, f.engine.run(f.requests.read()!!))
        val hook = f.paths.home.resolve(".bashrc").readText()
        assertTrue(hook.contains("export PATH"))
        assertTrue(!hook.contains("tx11start"))
        assertEquals("n", f.runner.environments().first { it["NATIVEDESK_STAGE"] != null }["de_on_startup"])
    }

    @Test
    fun failingZshStartupSwitchesTheLoginShellToBash() {
        val f = fixture(handler = { command, _ ->
            val script = command.lastOrNull().orEmpty()
            if (script.contains("zsh -ic 'echo ok'")) CommandResult(1, stderr = "zsh: bad rc") else CommandResult(0)
        })
        assertEquals(SetupResult.SUCCESS, f.engine.run(f.requests.read()!!))
        assertTrue(f.runner.scripts().any { it.contains("ln -s") && it.contains("/bash") })
        assertTrue(f.state.load().isComplete)
    }

    @Test
    fun failingBashStartupFailsSetupInsteadOfCompleting() {
        val f = fixture(handler = { command, _ ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.contains("zsh -ic 'echo ok'") -> CommandResult(1)
                script.contains("bash -ic 'echo ok'") -> CommandResult(1, stderr = "bash: bad rc")
                else -> CommandResult(0)
            }
        })
        assertEquals(SetupResult.FAILED, f.engine.run(f.requests.read()!!))
        assertEquals(SetupStep.VERIFY, f.state.load().step)
        assertTrue(!f.state.load().isComplete)
        assertTrue(!f.paths.autostartEnabled.exists())
    }

    @Test
    fun repeatedRunIsIdempotent() {
        val f = fixture()
        assertEquals(SetupResult.SUCCESS, f.engine.run(f.requests.read()!!))
        val calls = f.runner.calls.size
        assertEquals(SetupResult.ALREADY_COMPLETE, f.engine.run(f.requests.read()!!))
        assertEquals(calls, f.runner.calls.size)
    }

    @Test
    fun resumeStartsAtTheFailedStep() {
        val f = fixture()
        f.state.save(
            InstallState(
                step = SetupStep.BASE,
                status = InstallStatus.FAILED,
                completedSteps = listOf(SetupStep.VALIDATE, SetupStep.STORAGE, SetupStep.CHECK),
            ),
        )
        assertEquals(SetupResult.SUCCESS, f.engine.resume())
        val stages = f.runner.environments().mapNotNull { it["NATIVEDESK_STAGE"] }
        assertEquals("base", stages.first())
        assertTrue(stages.none { it == "validate" })
        assertTrue(f.state.load().isComplete)
    }

    @Test
    fun completeStateRestoresFinalizeMarkersAfterAProcessDeath() {
        val f = fixture()
        f.state.save(
            InstallState(
                status = InstallStatus.COMPLETE,
                step = SetupStep.FINALIZE,
                completedSteps = SetupStep.entries,
            ),
        )
        assertEquals(SetupResult.ALREADY_COMPLETE, f.engine.run(f.requests.read()!!))
        assertTrue(f.paths.autostartEnabled.isFile)
        assertTrue(f.paths.provisionedMarker.isFile)
        assertTrue(f.paths.installComplete.isFile)
    }

    @Test
    fun completeStateDoesNotNeedTheOriginalRequest() {
        val f = fixture()
        f.state.save(
            InstallState(
                status = InstallStatus.COMPLETE,
                step = SetupStep.FINALIZE,
                completedSteps = SetupStep.entries,
            ),
        )
        f.requests.clear()
        assertEquals(SetupResult.ALREADY_COMPLETE, f.engine.resume())
        assertTrue(f.paths.autostartEnabled.isFile)
        assertTrue(f.paths.installComplete.isFile)
    }

    @Test
    fun setupDeletesAStaleGateMarkerAtStartAndKeepsItClosedOnFailure() {
        val f = fixture(free = 1L * 1024 * 1024 * 1024)
        f.paths.installComplete.writeText("stale\n")
        assertEquals(SetupResult.FAILED, f.engine.run(f.requests.read()!!))
        assertTrue(!f.paths.installComplete.exists())
    }

    @Test
    fun shellStartupHookIsInstalledOnlyDuringFinalize() {
        val f = fixture()
        f.paths.stateDir.resolve("startup-bashrc").writeText("# NativeDesk bash startup\nexport NATIVEDESK=1\n")
        f.requests.write(SetupRequest(f.requests.read()!!.scriptPath, mapOf("chosen_shell_name" to "bash")))
        assertEquals(SetupResult.SUCCESS, f.engine.run(f.requests.read()!!))
        val bashrc = f.paths.home.resolve(".bashrc").readText()
        assertTrue(bashrc.contains("# >>> NativeDesk shell startup >>>"))
        assertTrue(bashrc.contains("export NATIVEDESK=1"))
        assertTrue(f.paths.installComplete.isFile)
    }

    @Test
    fun validationAndTheShellFallbackUseNonLoginShells() {
        val f = fixture()
        assertEquals(SetupResult.SUCCESS, f.engine.run(f.requests.read()!!))
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        assertTrue(commands.any { it.contains(" -c ") && it.contains("command -v bash") })
        assertTrue(commands.none { it.contains(" -lc ") })
    }

    @Test
    fun lockPreventsTwoRuns() {
        val f = fixture()
        val handle = InstallLock(f.paths.installLockFile).tryAcquire()!!
        try {
            assertEquals(SetupResult.BUSY, f.engine.run(f.requests.read()!!))
        } finally {
            handle.close()
        }
    }

    @Test
    fun aptDryRunFailureStopsBeforeAnyPackageInstall() {
        val f = fixture(free = 8L * 1024 * 1024 * 1024) { command, environment ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.endsWith("fake-setup.sh") && environment["NATIVEDESK_STAGE"] == "check" ->
                    CommandResult(0, stdout = "[ND_BATCH] base xfce4 pulseaudio\n")
                script.endsWith("fake-setup.sh") -> CommandResult(0)
                command.contains("-s") -> CommandResult(1, stderr = "E: Unable to locate package xfce4")
                else -> CommandResult(0)
            }
        }

        assertEquals(SetupResult.FAILED, f.engine.run(f.requests.read()!!))
        val state = f.state.load()
        assertEquals(SetupStep.CHECK, state.step)
        assertTrue(state.message.contains("Package check failed"))
        assertTrue(
            f.runner.calls.none { call ->
                val command = call.command.joinToString(" ")
                command.contains(" install ") && !command.contains(" -s ")
            },
        )
    }

    @Test
    fun fullUpgradeRunsBeforeTheFirstInstallBatch() {
        val f = fixture { command, environment ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.endsWith("fake-setup.sh") && environment["NATIVEDESK_STAGE"] == "check" ->
                    CommandResult(0, stdout = "[ND_BATCH] base xfce4\n")
                script.endsWith("fake-setup.sh") -> CommandResult(0)
                command.contains("-s") -> CommandResult(0)
                else -> CommandResult(0)
            }
        }

        assertEquals(SetupResult.SUCCESS, f.engine.run(f.requests.read()!!))
        val commands = f.runner.calls.map { it.command.joinToString(" ") }
        val upgrade = commands.indexOfFirst { it.contains("full-upgrade") }
        val install = commands.indexOfFirst { it.contains(" install ") && !it.contains(" -s ") }
        assertTrue("commands=$commands", upgrade >= 0)
        assertTrue("commands=$commands", install > upgrade)
    }

    @Test
    fun fullUpgradeFailureFailsAtTheUpgradeStep() {
        val f = fixture { command, environment ->
            val script = command.lastOrNull().orEmpty()
            when {
                script.endsWith("fake-setup.sh") && environment["NATIVEDESK_STAGE"] == "check" ->
                    CommandResult(0, stdout = "[ND_BATCH] base xfce4\n")
                script.endsWith("fake-setup.sh") -> CommandResult(0)
                command.contains("full-upgrade") -> CommandResult(100, stderr = "E: full upgrade failed")
                else -> CommandResult(0)
            }
        }
        f.paths.aptTermLog.parentFile.mkdirs()
        f.paths.aptTermLog.writeText((1..40).joinToString("\n") { "upgrade-line-$it" } + "\n")

        assertEquals(SetupResult.FAILED, f.engine.run(f.requests.read()!!))
        val state = f.state.load()
        assertEquals(SetupStep.UPGRADE, state.step)
        assertTrue(state.message.contains("Failing command:"))
        assertTrue(state.message.contains("full-upgrade"))
        assertTrue(
            f.runner.calls.none { call ->
                val command = call.command.joinToString(" ")
                command.contains(" install ") && !command.contains(" -s ")
            },
        )
    }

    @Test
    fun verifySourcesInteractiveStartupFilesWithoutAPty() {
        val f = fixture()
        assertEquals(SetupResult.SUCCESS, f.engine.run(f.requests.read()!!))
        val scripts = f.runner.scripts()
        assertTrue(scripts.none { it.contains("script -qec") })
        assertTrue(scripts.any { it.contains("zsh -ic 'echo ok'") })
        assertTrue(scripts.any { it.contains("bash -ic 'echo ok'") })
    }

    @Test
    fun lowStorageFailsAtTheStorageStep() {
        val f = fixture(free = 1L * 1024 * 1024 * 1024)
        assertEquals(SetupResult.FAILED, f.engine.run(f.requests.read()!!))
        val state = f.state.load()
        assertEquals(InstallStatus.FAILED, state.status)
        assertEquals(SetupStep.STORAGE, state.step)
        assertTrue(state.message.contains("storage", ignoreCase = true))
    }
}
