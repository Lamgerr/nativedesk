package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class RepairLadderTest {
    private fun fixture(): Triple<DesktopPaths, FakeCommandRunner, SoftwareRenderingStore> {
        val root = Files.createTempDirectory("nativedesk-repair").toFile()
        val paths = DesktopPaths(root, root.resolve("usr"))
        paths.ensureDirectories()
        paths.bash.writeText("")
        paths.tx11start.writeText("")
        return Triple(paths, FakeCommandRunner(), SoftwareRenderingStore(paths.renderingMode))
    }

    @Test
    fun componentRungRestartsOnlyTheDisplay() {
        val (paths, runner, software) = fixture()
        val ladder = RepairLadder(paths, runner, software)
        assertTrue(ladder.execute(RepairRung.COMPONENT, CheckId.DISPLAY))
        val scripts = runner.scripts()
        assertTrue(scripts.any { it.contains("pkill -f '[t]ermux-x11") })
        assertTrue(scripts.any { it.contains("rm -f") })
        assertTrue(scripts.any { it.contains("tx11start") })
        // Restarting X must also clear its old session children.
        assertTrue(scripts.any { it.contains("[x]fce4-session") })
    }

    @Test
    fun sessionRungRestartsOnlyTheSession() {
        val (paths, runner, software) = fixture()
        val ladder = RepairLadder(paths, runner, software)
        assertTrue(ladder.execute(RepairRung.SESSION, CheckId.SESSION))
        val scripts = runner.scripts()
        assertTrue(scripts.any { it.contains("pkill -f '[x]fce4-session") })
        assertTrue(scripts.any { it.contains("tx11start") })
        assertFalse(scripts.any { it.contains("pkill -f '[t]ermux-x11") })
    }

    @Test
    fun hardResetClearsTheDisplayAndRestartsIt() {
        val (paths, runner, software) = fixture()
        val ladder = RepairLadder(paths, runner, software)
        assertTrue(ladder.execute(RepairRung.HARD_RESET, CheckId.DISPLAY))
        val scripts = runner.scripts()
        assertTrue(scripts.any { it.contains("pkill -f '[t]ermux-x11") })
        assertTrue(scripts.any { it.contains("rm -f") && it.contains("X0") })
        assertTrue(scripts.any { it.contains("tx11start") })
    }

    @Test
    fun audioRungRestartsPulseAndKeyring() {
        val (paths, runner, software) = fixture()
        val ladder = RepairLadder(paths, runner, software)
        assertTrue(ladder.execute(RepairRung.COMPONENT, CheckId.AUDIO_KEYRING))
        val scripts = runner.scripts()
        assertTrue(scripts.any { it.contains("pulseaudio --start") })
        assertTrue(scripts.any { it.contains("gnome-keyring-daemon") })
    }

    @Test
    fun failedRungDoesNothing() {
        val (paths, runner, software) = fixture()
        val ladder = RepairLadder(paths, runner, software)
        assertFalse(ladder.execute(RepairRung.FAILED, null))
        assertEquals(0, runner.calls.size)
    }

    @Test
    fun softwareRungIsRememberedAndRestartsX() {
        val (paths, runner, software) = fixture()
        val ladder = RepairLadder(paths, runner, software)
        assertTrue(ladder.execute(RepairRung.SOFTWARE_RENDERING, CheckId.RENDERING))
        assertTrue(software.isSoftware())
        assertTrue(runner.scripts().any { it.contains("tx11start") })
    }

    @Test
    fun packageRungRepairsThenResumesMissingSteps() {
        val (paths, runner, software) = fixture()
        var resumed = false
        val ladder = RepairLadder(paths, runner, software, MissingStepRepair { resumed = true; true })
        assertTrue(ladder.execute(RepairRung.PACKAGES, CheckId.PACKAGES))
        assertTrue(resumed)
        val scripts = runner.scripts()
        assertTrue(scripts.any { it.contains("dpkg --configure -a") })
        assertTrue(scripts.any { it.contains("--fix-broken install") })
        assertTrue(scripts.any { it.contains("install pulseaudio dbus gnome-keyring") })
    }

    @Test
    fun resetConfigMovesOnlyDesktopConfig() {
        val (paths, runner, software) = fixture()
        val ladder = RepairLadder(paths, runner, software)
        assertTrue(ladder.execute(RepairRung.RESET_CONFIG, CheckId.SESSION))
        assertTrue(runner.scripts().any { it.contains(".config/xfce4") && it.contains("nativedesk-reset") })
    }

    @Test
    fun processPatternsDoNotMatchTheirOwnCommandLine() {
        val (paths, runner, software) = fixture()
        RepairLadder(paths, runner, software).execute(RepairRung.HARD_RESET, CheckId.DISPLAY)
        val repairScripts = runner.scripts().filter { it.contains("pkill -f") }
        assertTrue(repairScripts.isNotEmpty())
        assertTrue(repairScripts.none { Regex("termux-x11|Xwayland|xfce4-session").containsMatchIn(it) })
    }

    @Test
    fun repairGateAllowsOneOwner() {
        val gate = RepairGate()
        assertTrue(gate.tryEnter())
        assertFalse(gate.tryEnter())
        assertTrue(gate.isRepairing)
        gate.exit()
        assertFalse(gate.isRepairing)
        assertTrue(gate.tryEnter())
        gate.exit()
    }

    @Test
    fun componentRungFallsThroughForNonComponentChecks() {
        val (paths, runner, software) = fixture()
        val ladder = RepairLadder(paths, runner, software)
        assertFalse(ladder.execute(RepairRung.COMPONENT, CheckId.PREFIX))
        assertEquals(0, runner.calls.size)
    }
}
