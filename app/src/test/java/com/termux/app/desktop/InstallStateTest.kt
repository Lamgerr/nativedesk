package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class InstallStateTest {
    @Test
    fun schemaZeroIsMigratedBeforeParsing() {
        val state = InstallState.fromMap(
            mapOf(
                "schema" to 0,
                "step" to "verify",
                "status" to "complete",
                "completedSteps" to listOf("validate", "storage", "verify"),
            ),
        )
        assertEquals(INSTALL_STATE_SCHEMA, state.schema)
        assertEquals(SetupStep.VERIFY, state.step)
        assertEquals(InstallStatus.COMPLETE, state.status)
    }

    @Test
    fun unknownStepsAndStatusAreIgnored() {
        val state = InstallState.fromMap(
            mapOf("step" to "future-step", "status" to "future-status", "completedSteps" to listOf("future")),
        )
        assertNull(state.step)
        assertEquals(InstallStatus.IDLE, state.status)
        assertEquals(emptyList<SetupStep>(), state.completedSteps)
    }

    @Test(expected = IllegalArgumentException::class)
    fun newerSchemaIsRejected() {
        InstallState.migrate(emptyMap(), INSTALL_STATE_SCHEMA + 1)
    }

    @Test
    fun twoStoresCanSaveTheSameFileConcurrently() {
        val root = Files.createTempDirectory("nativedesk-state").toFile()
        val file = File(root, ".nativedesk/state.json")
        val first = StateStore(file)
        val second = StateStore(file)
        val errors = mutableListOf<Throwable>()
        val threads = listOf(first, second).map { store ->
            Thread {
                repeat(100) {
                    try {
                        store.save(InstallState(step = SetupStep.CONFIGURE, status = InstallStatus.RUNNING, completedSteps = listOf(SetupStep.VALIDATE)))
                    } catch (throwable: Throwable) {
                        synchronized(errors) { errors += throwable }
                    }
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(errors.toString(), errors.isEmpty())
        assertTrue(file.isFile)
        assertFalse(file.readText().isBlank())
    }

    @Test
    fun saveIntoAnUnwritablePathDoesNotCrash() {
        val root = Files.createTempDirectory("nativedesk-state-blocked").toFile()
        val blocker = File(root, "not-a-directory").apply { writeText("x") }
        StateStore(File(blocker, "state.json")).save(InstallState(status = InstallStatus.RUNNING))
    }
}
