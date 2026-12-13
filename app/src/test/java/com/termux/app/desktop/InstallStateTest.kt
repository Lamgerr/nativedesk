package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
}
