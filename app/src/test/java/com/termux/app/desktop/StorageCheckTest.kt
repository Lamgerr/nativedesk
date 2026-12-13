package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageCheckTest {
    @Test
    fun setupRequiresFiveGigabytes() {
        assertEquals(5L * 1024 * 1024 * 1024, StorageRequirements.SETUP_REQUIRED_BYTES)
        assertTrue(checkStorage(5L * 1024 * 1024 * 1024).ok)
        assertFalse(checkStorage(5L * 1024 * 1024 * 1024 - 1).ok)
    }

    @Test
    fun lowSpaceIsReportedSeparately() {
        val result = checkStorage(200L * 1024 * 1024)
        assertFalse(result.ok)
        assertTrue(result.low)
        assertTrue(result.message.contains("5.0 GB"))
    }

    @Test
    fun healthySpaceHasAPlainMessage() {
        val result = checkStorage(8L * 1024 * 1024 * 1024)
        assertTrue(result.ok)
        assertFalse(result.low)
        assertTrue(result.message.contains("8.0 GB"))
    }
}
