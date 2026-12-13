package com.termux.app.desktop

import java.io.File

/** Reads KEY="value" lines from the generated nativedesk-minimal.conf. */
fun readConfigValue(file: File, key: String, fallback: String): String {
    if (!file.isFile) return fallback
    return try {
        file.readLines().asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')
            ?.trim()
            ?.removeSurrounding("\"")
            ?.removeSurrounding("'")
            ?.ifEmpty { fallback }
            ?: fallback
    } catch (_: Throwable) {
        fallback
    }
}

fun sessionCommand(paths: DesktopPaths): String =
    readConfigValue(paths.profile, "de_startup", "xfce4-session")

/** User-visible log files. */
object DesktopLog {
    private val lastLines = mutableMapOf<String, String>()

    @Synchronized
    fun append(file: File, line: String) {
        try {
            file.parentFile?.mkdirs()
            val key = file.absolutePath
            var previous = lastLines[key]
            val kept = mutableListOf<String>()
            for (part in line.lineSequence()) {
                if (part == previous) continue
                kept += part
                previous = part
            }
            if (kept.isEmpty()) return
            file.appendText(kept.joinToString("\n") + "\n")
            lastLines[key] = kept.last()
        } catch (_: Throwable) {
        }
    }

    fun read(paths: DesktopPaths, maxChars: Int = 120_000): String {
        val sections = listOf(paths.setupLog, paths.desktopLogFile, paths.terminalLog, paths.kittyLog)
            .filter { it.isFile }
            .map { "===== ${it.name} =====\n" + runCatching { it.readText() }.getOrDefault("") }
        return sections.joinToString("\n\n").takeLast(maxChars)
    }
}
