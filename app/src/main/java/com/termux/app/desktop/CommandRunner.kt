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

/** A process that may outlive the launch call (Kitty). */
interface RunningProcess {
    fun waitFor(timeoutMs: Long): Boolean
    fun exitCode(): Int?
    fun stderrTail(): String
    fun destroy()
}

/** Every shell call made by the desktop stack goes through this seam. */
interface CommandRunner {
    fun run(
        command: List<String>,
        environment: Map<String, String> = emptyMap(),
        workingDirectory: File? = null,
        timeoutMs: Long = 5_000L,
    ): CommandResult

    /**
     * Same as [run], but also reports every output line as it arrives. The
     * default implementation keeps simple fake runners working in tests.
     */
    fun runStreaming(
        command: List<String>,
        environment: Map<String, String> = emptyMap(),
        workingDirectory: File? = null,
        timeoutMs: Long = 5_000L,
        onLine: (String) -> Unit,
    ): CommandResult = run(command, environment, workingDirectory, timeoutMs)

    /** Starts a long-lived process, or returns null when it cannot start. */
    fun start(
        command: List<String>,
        environment: Map<String, String> = emptyMap(),
        workingDirectory: File? = null,
    ): RunningProcess? = null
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
    ): CommandResult = execute(command, environment, workingDirectory, timeoutMs, null)

    override fun runStreaming(
        command: List<String>,
        environment: Map<String, String>,
        workingDirectory: File?,
        timeoutMs: Long,
        onLine: (String) -> Unit,
    ): CommandResult = execute(command, environment, workingDirectory, timeoutMs, onLine)

    override fun start(
        command: List<String>,
        environment: Map<String, String>,
        workingDirectory: File?,
    ): RunningProcess? {
        if (command.isEmpty()) return null
        val builder = ProcessBuilder(command)
        if (workingDirectory != null) builder.directory(workingDirectory)
        builder.environment().putAll(environment)
        val process = try {
            builder.start()
        } catch (_: Throwable) {
            return null
        }
        val stderr = StringBuilder()
        val outThread = thread(name = "nativedesk-kitty-out", isDaemon = true) {
            drain(process.inputStream, StringBuilder(), null)
        }
        val errThread = thread(name = "nativedesk-kitty-err", isDaemon = true) {
            drain(process.errorStream, stderr, null)
        }
        return object : RunningProcess {
            override fun waitFor(timeoutMs: Long): Boolean =
                process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            override fun exitCode(): Int? = if (process.isAlive) null else runCatching { process.exitValue() }.getOrNull()
            override fun stderrTail(): String = synchronized(stderr) { stderr.toString().takeLast(2_000) }
            override fun destroy() {
                process.destroy()
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                outThread.join(250)
                errThread.join(250)
            }
        }
    }

    private fun execute(
        command: List<String>,
        environment: Map<String, String>,
        workingDirectory: File?,
        timeoutMs: Long,
        onLine: ((String) -> Unit)?,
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
            drain(process.inputStream, stdout, onLine)
        }
        val errThread = thread(name = "nativedesk-stderr", isDaemon = true) {
            drain(process.errorStream, stderr, onLine)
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

    private fun drain(stream: InputStream, target: StringBuilder, onLine: ((String) -> Unit)?) {
        val line = StringBuilder()
        fun flushLine() {
            if (line.isEmpty()) return
            val text = line.toString()
            line.setLength(0)
            if (onLine != null) {
                try {
                    onLine(text)
                } catch (_: Throwable) {
                }
            }
        }
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    for (index in 0 until count) {
                        val character = buffer[index]
                        synchronized(target) {
                            if (target.length < MAX_CAPTURE) target.append(character)
                        }
                        if (character == '\n') flushLine() else if (character == '\r') line.setLength(0) else line.append(character)
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            flushLine()
        }
    }

    private companion object {
        const val MAX_CAPTURE = 256 * 1024
    }
}
