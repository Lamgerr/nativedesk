package com.termux.app

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

enum class ConsoleStyle { Normal, Primary, Dim, Ok, Error }
data class ConsoleLine(val text: String, val style: ConsoleStyle = ConsoleStyle.Normal)

object NativeDeskProvisioning {
    private val ansi = Regex("\u001B\\[[;\\d]*[A-Za-z]")
    private val progressMarker = Regex("\\[ND_PROGRESS] (\\d+)/(\\d+) (.+)")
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
        fun emitProgress(fraction: Float, message: String, remaining: Int) { main.post { onProgress(fraction, message, remaining) } }

        fun readerThread(stream: java.io.InputStream, error: Boolean) = Thread {
            BufferedReader(InputStreamReader(stream)).useLines { lines ->
                lines.forEach { raw ->
                    val line = ansi.replace(raw, "").trimEnd()
                    if (line.isEmpty()) return@forEach
                    val match = progressMarker.find(line)
                    if (match != null) {
                        val current = match.groupValues[1].toIntOrNull() ?: 0
                        val total = match.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
                        val message = match.groupValues[3]
                        val fraction = (current.toFloat() / total).coerceIn(0f, 1f)
                        val elapsed = (System.currentTimeMillis() - startedAt.get()).coerceAtLeast(1)
                        val remaining = if (fraction > 0f) ((elapsed / fraction - elapsed) / 1000f).toInt().coerceAtLeast(0) else 360
                        emitProgress(fraction, message, remaining)
                        emit(ConsoleLine(message, ConsoleStyle.Primary))
                    } else {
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
            }
        }

        val stdout = readerThread(process.inputStream, false).apply { start() }
        val stderr = readerThread(process.errorStream, true).apply { start() }
        val exitCode = process.waitFor()
        stdout.join(); stderr.join()
        val success = exitCode == 0 && File(home, ".nativedesk-provisioned").isFile
        if (success) emit(ConsoleLine("✓ Desktop ready", ConsoleStyle.Ok))
        else emit(ConsoleLine("✗ Installation failed with exit code $exitCode", ConsoleStyle.Error))
        return success
    }
}
