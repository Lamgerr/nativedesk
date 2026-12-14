package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class InstallGateTest {
    @Test
    fun completeStateWithoutTheMarkerKeepsTheGateClosed() {
        val marker = Files.createTempFile("nativedesk-gate", ".marker").toFile()
        marker.delete()
        val state = InstallState(
            status = InstallStatus.COMPLETE,
            step = SetupStep.FINALIZE,
            completedSteps = SetupStep.entries,
        )
        assertFalse(InstallGate.isOpen(state, marker))
        marker.writeText("complete\n")
        assertTrue(InstallGate.isOpen(state, marker))
    }

    @Test
    fun markerWithoutCompleteStateKeepsTheGateClosed() {
        val marker = File.createTempFile("nativedesk-gate", ".marker")
        marker.writeText("complete\n")
        val state = InstallState(status = InstallStatus.RUNNING, step = SetupStep.BASE)
        assertFalse(InstallGate.isOpen(state, marker))
    }
}
