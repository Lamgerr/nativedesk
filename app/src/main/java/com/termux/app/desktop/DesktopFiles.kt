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

/** Remembers a software-rendering fallback chosen by the repair ladder. */
class SoftwareRenderingStore(private val file: File) {
    fun isSoftware(): Boolean =
        file.isFile && runCatching { file.readText().trim() }.getOrDefault("") == "software"

    fun setSoftware(enabled: Boolean) {
        file.parentFile?.mkdirs()
        file.writeText(if (enabled) "software\n" else "hardware\n")
    }
}

/** User-visible log files. */
object DesktopLog {
    fun append(file: File, line: String) {
        try {
            file.parentFile?.mkdirs()
            file.appendText(line + "\n")
        } catch (_: Throwable) {
        }
    }

    fun read(paths: DesktopPaths, maxChars: Int = 120_000): String {
        val sections = listOf(
            paths.setupLog,
            paths.x11Log,
            paths.sessionLog,
            paths.terminalLog,
            paths.anrLog,
            paths.desktopLog,
            paths.healthLog,
        )
            .filter { it.isFile }
            .map { "===== ${it.name} =====\n" + runCatching { it.readText() }.getOrDefault("") }
        return sections.joinToString("\n\n").takeLast(maxChars)
    }
}
