package com.termux.app.desktop

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.util.UUID

/**
 * Process-wide install lock at ~/.nativedesk/install.lock.
 *
 * The OS file lock is authoritative: a lock left behind by a killed process
 * disappears with that process, so a stale file is reclaimed automatically.
 * The file contents are only diagnostic.
 */
class InstallLock(private val file: File) {
    class Handle internal constructor(
        private val access: RandomAccessFile,
        private val lock: FileLock,
    ) : Closeable {
        override fun close() {
            try {
                lock.release()
            } catch (_: IOException) {
            } finally {
                try {
                    access.close()
                } catch (_: IOException) {
                }
            }
        }
    }

    fun tryAcquire(owner: String = UUID.randomUUID().toString(), now: Long = System.currentTimeMillis()): Handle? {
        file.parentFile?.mkdirs()
        val access = try {
            RandomAccessFile(file, "rw")
        } catch (_: IOException) {
            return null
        }
        val lock = try {
            access.channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        } catch (_: IOException) {
            null
        }
        if (lock == null) {
            try {
                access.close()
            } catch (_: IOException) {
            }
            return null
        }
        try {
            access.setLength(0)
            access.write("owner=$owner\ntime=$now\n".toByteArray(Charsets.UTF_8))
            access.channel.force(true)
        } catch (_: IOException) {
            lock.release()
            access.close()
            return null
        }
        return Handle(access, lock)
    }

    fun isHeld(): Boolean {
        if (!file.exists()) return false
        return try {
            RandomAccessFile(file, "rw").use { access ->
                val lock = try {
                    access.channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                } catch (_: IOException) {
                    null
                }
                if (lock == null) {
                    true
                } else {
                    lock.release()
                    false
                }
            }
        } catch (_: IOException) {
            true
        }
    }

    fun readOwner(): String? {
        if (!file.isFile) return null
        return try {
            file.readLines().firstOrNull { it.startsWith("owner=") }?.substringAfter("owner=")
        } catch (_: IOException) {
            null
        }
    }

    /** Removes a lock file only when no live process holds it. */
    fun clearIfStale(): Boolean {
        if (!file.exists()) return false
        if (isHeld()) return false
        return file.delete()
    }
}
