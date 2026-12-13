package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class InstallLockTest {
    @Test
    fun onlyOneOwnerAndStaleFileIsReclaimed() {
        val root = Files.createTempDirectory("nativedesk-lock").toFile()
        val file = root.resolve("install.lock")
        val lock = InstallLock(file)
        val handle = lock.tryAcquire()
        assertNotNull(handle)
        assertTrue(lock.isHeld())
        assertNull(lock.tryAcquire())
        assertFalse(lock.clearIfStale())
        handle!!.close()
        assertFalse(lock.isHeld())
        assertTrue(lock.clearIfStale())
        assertFalse(file.exists())
    }
}
