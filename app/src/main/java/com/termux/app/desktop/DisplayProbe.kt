package com.termux.app.desktop

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Answers only when connect() to the X socket succeeds. */
fun interface DisplayProbe {
    fun canConnect(timeoutMs: Long): Boolean
}

class UnixDisplayProbe(private val socketPath: String) : DisplayProbe {
    override fun canConnect(timeoutMs: Long): Boolean {
        val socket = LocalSocket()
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "nativedesk-display-probe").apply { isDaemon = true }
        }
        return try {
            val future = executor.submit<Boolean> {
                socket.connect(
                    LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM),
                )
                true
            }
            future.get(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { socket.close() }
            executor.shutdownNow()
        }
    }
}
