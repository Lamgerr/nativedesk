package com.termux.app.desktop

import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class AptBatch(val name: String, val packages: List<String>) {
    fun deduplicated(): AptBatch = copy(packages = packages.distinct())
}

data class AptPreflight(
    val ok: Boolean,
    val message: String,
    val freeBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val diskBytes: Long = 0L,
    val requiredBytes: Long = 0L,
)

data class AptInstallResult(
    val ok: Boolean,
    val batch: String,
    val exitCode: Int = 0,
    val message: String = "",
)

/** Reads and writes the batch plan emitted by the setup script. */
object AptPlan {
    private const val PREFIX = "[ND_BATCH]"
    private val SAFE_PACKAGE = Regex("^[A-Za-z0-9][A-Za-z0-9.+_-]*$")

    fun parse(text: String): List<AptBatch> = text.lineSequence()
        .mapNotNull { line ->
            val trimmed = line.trim()
            if (!trimmed.startsWith(PREFIX)) return@mapNotNull null
            val fields = trimmed.removePrefix(PREFIX).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val name = fields.firstOrNull() ?: return@mapNotNull null
            val packages = fields.drop(1).filter { SAFE_PACKAGE.matches(it) }.distinct()
            if (packages.isEmpty()) null else AptBatch(name, packages)
        }
        .toList()

    fun write(file: File, batches: List<AptBatch>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(batches.joinToString("\n") { batch ->
            "$PREFIX ${batch.name} ${batch.packages.joinToString(" ")}"
        } + "\n")
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    fun read(file: File): List<AptBatch> =
        if (!file.isFile) emptyList() else runCatching { parse(file.readText()) }.getOrDefault(emptyList())
}

/**
 * One owner for package installs. It preflights the whole plan from apt's
 * simulation, installs one batch at a time, repairs a failed dpkg state before
 * retrying, and always explains a failure with apt's own output and term.log.
 */
class AptInstaller(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val log: (String) -> Unit = {},
    private val freeBytes: () -> Long = { paths.usableSpace() },
    private val termLog: File = paths.aptTermLog,
    private val marginBytes: Long = 1024L * 1024L * 1024L,
) {
    fun preflight(batches: List<AptBatch>): AptPreflight {
        val packages = batches.flatMap { it.packages }.distinct()
        if (packages.isEmpty()) return AptPreflight(ok = true, message = "No packages to install.")
        val result = runCommand(
            "apt preflight",
            listOf(paths.aptGet.absolutePath, "-s", "--no-install-recommends", "install") + packages,
            timeoutMs = 30_000,
        )
        if (!result.succeeded) {
            return AptPreflight(
                ok = false,
                message = "Could not calculate the package download size.\n${result.combined()}\n${termTail()}",
            )
        }
        val text = result.combined()
        val disk = parseSize(text, DISK_PATTERN)
        val download = parseSize(text, DOWNLOAD_PATTERN) ?: 0L
        if (disk == null) {
            return AptPreflight(
                ok = false,
                message = "Could not read apt's disk-space estimate.\n$text\n${termTail()}",
            )
        }
        val required = disk + download + marginBytes
        val free = freeBytes()
        val message = "Need ${gb(required)} GB free, have ${gb(free)} GB."
        if (free < required) {
            log(message)
            log("apt needs ${gb(disk)} GB on disk plus ${gb(download)} GB to download and a 1 GB margin.")
            return AptPreflight(false, message, free, download, disk, required)
        }
        log(message)
        return AptPreflight(true, message, free, download, disk, required)
    }

    fun install(batches: List<AptBatch>): AptInstallResult {
        for (batch in batches) {
            val result = installBatch(batch)
            if (!result.ok) return result
        }
        return AptInstallResult(ok = true, batch = "all", message = "All package batches installed.")
    }

    fun installBatch(batch: AptBatch): AptInstallResult {
        val safe = batch.deduplicated()
        if (safe.packages.isEmpty()) return AptInstallResult(ok = true, batch = safe.name)
        log("apt batch ${safe.name}: ${safe.packages.size} packages")
        val first = aptInstall(safe)
        if (first.succeeded) {
            clean()
            return AptInstallResult(ok = true, batch = safe.name, message = "Batch ${safe.name} installed.")
        }
        log("apt batch ${safe.name} failed with exit ${first.exitCode}; repairing dpkg state before retrying.")
        if (!repair()) {
            return failure(safe, first, "dpkg repair failed; not retrying.")
        }
        val retry = aptInstall(safe)
        if (!retry.succeeded) {
            return failure(safe, retry, "retry failed.")
        }
        clean()
        return AptInstallResult(ok = true, batch = safe.name, message = "Batch ${safe.name} installed after repair.")
    }

    fun repair(): Boolean {
        val configure = runCommand("dpkg --configure -a", listOf(paths.dpkg.absolutePath, "--configure", "-a"), 0)
        if (!configure.succeeded) {
            log("dpkg --configure -a failed with exit ${configure.exitCode}.")
            return false
        }
        val fix = runCommand(
            "apt-get -f install -y",
            listOf(paths.aptGet.absolutePath, "-f", "install", "-y", "--no-install-recommends"),
            0,
        )
        if (!fix.succeeded) {
            log("apt-get -f install -y failed with exit ${fix.exitCode}.")
            return false
        }
        return true
    }

    fun termTail(): String {
        if (!termLog.isFile) return "apt term.log is unavailable at ${termLog.absolutePath}."
        val lines = runCatching { termLog.readLines().takeLast(TERM_TAIL_LINES) }.getOrNull().orEmpty()
        if (lines.isEmpty()) return "apt term.log is empty at ${termLog.absolutePath}."
        return "Last $TERM_TAIL_LINES lines of ${termLog.absolutePath}:\n${lines.joinToString("\n")}"
    }

    private fun aptInstall(batch: AptBatch): CommandResult = runCommand(
        "apt install ${batch.name}",
        listOf(
            paths.aptGet.absolutePath,
            "-y",
            "--no-install-recommends",
            "-o",
            "Dpkg::Options::=--force-confold",
            "install",
        ) + batch.packages,
        timeoutMs = 0,
    )

    private fun clean() {
        val result = runCommand("apt-get clean", listOf(paths.aptGet.absolutePath, "clean"), 30_000)
        if (!result.succeeded) log("apt-get clean failed with exit ${result.exitCode}; continuing.")
    }

    private fun failure(batch: AptBatch, result: CommandResult, reason: String): AptInstallResult {
        val output = result.combined().ifBlank { "apt produced no output." }
        val message = buildString {
            appendLine("Package batch '${batch.name}' failed (exit ${result.exitCode}); $reason")
            appendLine(output.takeLast(8_000))
            append(termTail())
        }
        log(message)
        return AptInstallResult(ok = false, batch = batch.name, exitCode = result.exitCode, message = message)
    }

    private fun runCommand(label: String, command: List<String>, timeoutMs: Long): CommandResult {
        log("Starting: $label")
        val streamed = AtomicBoolean(false)
        val result = runner.runStreaming(
            command = command,
            environment = paths.environment(),
            workingDirectory = paths.home,
            timeoutMs = timeoutMs,
            onLine = { line ->
                streamed.set(true)
                log(line)
            },
        )
        if (!streamed.get() && result.combined().isNotBlank()) log(result.combined())
        log("Completed: $label exit=${result.exitCode}")
        return result
    }

    private fun parseSize(text: String, pattern: Regex): Long? {
        val match = pattern.find(text) ?: return null
        val value = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val unit = match.groupValues[2].uppercase(Locale.US)
        val multiplier = when (unit) {
            "B" -> 1L
            "KB" -> 1_000L
            "MB" -> 1_000_000L
            "GB" -> 1_000_000_000L
            "TB" -> 1_000_000_000_000L
            "KIB" -> 1_024L
            "MIB" -> 1_048_576L
            "GIB" -> 1_073_741_824L
            "TIB" -> 1_099_511_627_776L
            else -> return null
        }
        return (value * multiplier).toLong()
    }

    private fun gb(bytes: Long): String = String.format(Locale.US, "%.1f", bytes.toDouble() / GIB)

    private companion object {
        const val TERM_TAIL_LINES = 30
        const val GIB = 1024.0 * 1024.0 * 1024.0
        val DISK_PATTERN = Regex(
            """After this operation,\s*([0-9][0-9.,]*)\s*([kKmMgGtT]?i?[bB])""",
            RegexOption.IGNORE_CASE,
        )
        val DOWNLOAD_PATTERN = Regex(
            """Need to get\s+([0-9][0-9.,]*)\s*([kKmMgGtT]?i?[bB])""",
            RegexOption.IGNORE_CASE,
        )
    }
}
