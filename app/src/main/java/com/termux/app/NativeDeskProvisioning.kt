package com.termux.app

import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

enum class ConsoleStyle { Normal, Primary, Dim, Ok, Error }
data class ConsoleLine(val text: String, val style: ConsoleStyle = ConsoleStyle.Normal)

object NativeDeskProvisioning {
    private val ansi = Regex("\u001B\\[[;\\d]*[A-Za-z]")
    private val progressMarker = Regex("\\[ND_PROGRESS] (\\d+)/(\\d+) (.+)")
    private val packageProgress = Regex("(?:^|\\s)(\\d{1,3})%")
    private val startedAt = java.util.concurrent.atomic.AtomicLong(0)

    fun run(
        context: android.content.Context,
        script: File,
        environment: Map<String, String>,
        workingDirectory: File,
        onOutput: (ConsoleLine) -> Unit,
        onProgress: (Float, String, Int) -> Unit,
    ): Boolean {
        startedAt.set(System.currentTimeMillis())
        val prefix = File(context.filesDir, "usr").absolutePath
        val home = File(context.filesDir, "home").absolutePath
        val tmp = File(prefix, "tmp").absolutePath
        val bash = File(prefix, "bin/bash").absolutePath
        val process = ProcessBuilder(bash, "-lc", "bash \"\$HOME/.nativedesk/setup-nativedesk.sh\"").apply {
            directory(workingDirectory)
            environment().apply {
                put("HOME", home)
                put("PREFIX", prefix)
                put("TMPDIR", tmp)
                put("PATH", "$prefix/bin:" + (get("PATH") ?: ""))
                put("DISPLAY", get("DISPLAY") ?: ":0")
                put("NATIVEDESK_ASSET_DIR", "$home/.nativedesk")
                put("NATIVEDESK_PACKAGES_FILE", "$home/.nativedesk/packages.list")
                putAll(environment)
            }
        }.start()

        val main = android.os.Handler(android.os.Looper.getMainLooper())
        fun emit(line: ConsoleLine) { main.post { onOutput(line) } }
        val currentStage = AtomicInteger(0)
        val stageCount = AtomicInteger(1)
        val highestProgress = AtomicReference(0f)
        fun emitProgress(fraction: Float, message: String) {
            val monotonicFraction = highestProgress.updateAndGet { previous -> maxOf(previous, fraction.coerceIn(0f, 1f)) }
            val elapsed = (System.currentTimeMillis() - startedAt.get()).coerceAtLeast(1)
            val remaining = if (monotonicFraction > 0f) {
                ((elapsed / monotonicFraction - elapsed) / 1000f).toInt().coerceAtLeast(0)
            } else {
                360
            }
            main.post { onProgress(monotonicFraction, message, remaining) }
        }

        fun readerThread(stream: java.io.InputStream, error: Boolean) = Thread {
            try {
                InputStreamReader(stream, Charsets.UTF_8).use { reader ->
                    val rawLine = StringBuilder()

                    fun handleLine(raw: String) {
                        val line = ansi.replace(raw, "").trim()
                        if (line.isEmpty()) return
                        val match = progressMarker.find(line)
                        if (match != null) {
                            val current = match.groupValues[1].toIntOrNull() ?: 0
                            val total = match.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
                            val message = match.groupValues[3]
                            currentStage.set(current.coerceIn(1, total))
                            stageCount.set(total)
                            val fraction = (current.toFloat() / total).coerceIn(0f, 1f)
                            emitProgress(fraction, message)
                            emit(ConsoleLine(message, ConsoleStyle.Primary))
                        } else {
                            val percent = packageProgress.find(line)?.groupValues?.get(1)?.toIntOrNull()
                            val stage = currentStage.get()
                            val total = stageCount.get().coerceAtLeast(1)
                            if (percent != null && stage > 0) {
                                val fraction = ((stage - 1) + percent.coerceIn(0, 100) / 100f) / total
                                emitProgress(fraction, line.take(500))
                            }
                            val style = when {
                                error -> ConsoleStyle.Error
                                line.startsWith("[NativeDesk::ERROR]") -> ConsoleStyle.Error
                                line.startsWith("[NativeDesk]") -> ConsoleStyle.Ok
                                line.startsWith("$") || line.startsWith("[ND_PROGRESS]") -> ConsoleStyle.Primary
                                else -> ConsoleStyle.Dim
                            }
                            emit(ConsoleLine(line.take(500), style))
                        }
                    }

                    val buffer = CharArray(4096)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        for (index in 0 until count) {
                            when (val character = buffer[index]) {
                                '\n', '\r' -> {
                                    handleLine(rawLine.toString())
                                    rawLine.setLength(0)
                                }
                                else -> if (character != '\u0000' && rawLine.length < 4096) rawLine.append(character)
                            }
                        }
                    }
                    if (rawLine.isNotEmpty()) handleLine(rawLine.toString())
                }
            } catch (throwable: Throwable) {
                // A broken console pipe must never take down the app process.
                android.util.Log.w("NativeDeskProvisioning", "Console reader stopped", throwable)
            }
        }

        val stdout = readerThread(process.inputStream, false).apply { start() }
        val stderr = readerThread(process.errorStream, true).apply { start() }
        val exitCode = try {
            process.waitFor()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroy()
            -1
        }

        // A detached child (for example a package post-install daemon) can keep
        // the pipe open after the setup shell exits. Closing our read end and
        // bounding the joins prevents the UI from sitting at the last stage
        // forever while still letting the desktop process continue.
        try { process.inputStream.close() } catch (ignored: Throwable) {}
        try { process.errorStream.close() } catch (ignored: Throwable) {}
        try { process.outputStream.close() } catch (ignored: Throwable) {}
        stdout.join(2000)
        stderr.join(2000)
        if (stdout.isAlive) stdout.interrupt()
        if (stderr.isAlive) stderr.interrupt()

        val success = exitCode == 0 && File(home, ".nativedesk-provisioned").isFile
        if (success) {
            emitProgress(1f, "Complete")
            emit(ConsoleLine("✓ Desktop ready", ConsoleStyle.Ok))
        } else {
            emit(ConsoleLine("✗ Installation failed with exit code $exitCode", ConsoleStyle.Error))
        }
        return success
    }
}
