package com.termux.app.desktop

import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class CommandResult(
    val exitCode: Int,
    val stdout: String = "",
    val stderr: String = "",
    val timedOut: Boolean = false,
) {
    val succeeded: Boolean get() = exitCode == 0 && !timedOut

    fun combined(): String = listOf(stdout.trim(), stderr.trim()).filter { it.isNotEmpty() }.joinToString("\n")
}

/** Every shell call made by the desktop supervisor goes through this seam. */
interface CommandRunner {
    fun run(
        command: List<String>,
        environment: Map<String, String> = emptyMap(),
        workingDirectory: File? = null,
        timeoutMs: Long = 5_000L,
    ): CommandResult
}

/**
 * Real process runner. Output is drained on separate threads so a chatty
 * child can never fill a pipe and deadlock the caller.
 */
class ProcessCommandRunner : CommandRunner {
    override fun run(
        command: List<String>,
        environment: Map<String, String>,
        workingDirectory: File?,
        timeoutMs: Long,
    ): CommandResult {
        if (command.isEmpty()) return CommandResult(-1, stderr = "Empty command")
        val builder = ProcessBuilder(command)
        if (workingDirectory != null) builder.directory(workingDirectory)
        builder.environment().putAll(environment)

        val process = try {
            builder.start()
        } catch (throwable: Throwable) {
            return CommandResult(-1, stderr = throwable.message ?: throwable.toString())
        }

        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val outThread = thread(name = "nativedesk-stdout", isDaemon = true) {
            drain(process.inputStream, stdout)
        }
        val errThread = thread(name = "nativedesk-stderr", isDaemon = true) {
            drain(process.errorStream, stderr)
        }

        val finished = if (timeoutMs <= 0) {
            process.waitFor()
            true
        } else {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        }

        if (!finished) {
            process.destroy()
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
        }
        outThread.join(500)
        errThread.join(500)
        try {
            process.inputStream.close()
            process.errorStream.close()
            process.outputStream.close()
        } catch (_: Throwable) {
        }

        val exit = try {
            if (finished) process.exitValue() else -1
        } catch (_: IllegalThreadStateException) {
            -1
        }
        return CommandResult(
            exitCode = exit,
            stdout = stdout.toString().take(MAX_CAPTURE),
            stderr = stderr.toString().take(MAX_CAPTURE),
            timedOut = !finished,
        )
    }

    private fun drain(stream: InputStream, target: StringBuilder) {
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    synchronized(target) {
                        if (target.length < MAX_CAPTURE) target.append(buffer, 0, count)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private companion object {
        const val MAX_CAPTURE = 256 * 1024
    }
}
