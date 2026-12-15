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
    /** Plan after dropping optional packages that cannot be installed. */
    val batches: List<AptBatch>? = null,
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
 * One owner for package installs. It checks free space, optionally runs apt's
 * simulation for missing packages, installs one batch at a time, repairs a
 * failed dpkg state before retrying, and explains failures with term.log.
 */
class AptInstaller(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val log: (String) -> Unit = {},
    private val freeBytes: () -> Long = { paths.usableSpace() },
    private val termLog: File = paths.aptTermLog,
) {
    fun preflight(batches: List<AptBatch>): AptPreflight {
        val free = freeBytes()
        if (free < StorageRequirements.SETUP_REQUIRED_BYTES) {
            return AptPreflight(false, "Need 5 GB free, have ${gb(free)}.", free)
        }
        val packages = batches.flatMap { it.packages }.distinct()
        if (packages.isEmpty()) return AptPreflight(ok = true, message = "No packages to install.", freeBytes = free)
        var result = simulateInstall(packages)
        if (!result.succeeded && hasBrokenInstalledPackages(result)) {
            // An unrelated package left in a broken state (for example samba
            // depending on a package the repository no longer carries) makes
            // apt refuse every transaction. Repair it non-interactively once,
            // then check the desktop packages again.
            log("package check found broken installed packages; repairing them before setup")
            repairBrokenInstalledPackages()
            result = simulateInstall(packages)
            if (!result.succeeded && hasBrokenInstalledPackages(result)) {
                if (removePackagesWithUnavailableDependencies(result, packages)) {
                    result = simulateInstall(packages)
                }
            }
        }
        if (!result.succeeded) {
            val filtered = dropUninstallableOptionalPackages(batches)
            if (filtered != batches) {
                val filteredPackages = filtered.flatMap { it.packages }.distinct()
                if (filteredPackages.isEmpty()) {
                    return AptPreflight(
                        true,
                        "Optional packages could not be installed; continuing without them.",
                        free,
                        filtered,
                    )
                }
                val retry = simulateInstall(filteredPackages)
                if (retry.succeeded) {
                    return AptPreflight(
                        true,
                        "Need 5 GB free, have ${gb(free)}. Optional packages skipped.",
                        free,
                        filtered,
                    )
                }
                result = retry
            }
            return AptPreflight(
                false,
                "Package check failed (exit ${result.exitCode}).\n${result.combined()}\n${termTail()}",
                free,
            )
        }
        return AptPreflight(true, "Need 5 GB free, have ${gb(free)}.", free, batches)
    }

    private fun dropUninstallableOptionalPackages(batches: List<AptBatch>): List<AptBatch> {
        if (batches.none { it.name == OPTIONAL_BATCH }) return batches
        return batches.mapNotNull { batch ->
            if (batch.name != OPTIONAL_BATCH) return@mapNotNull batch
            val kept = batch.packages.filter { packageName ->
                val check = simulateInstall(listOf(packageName))
                if (check.succeeded) return@filter true
                val reason = check.combined().lineSequence()
                    .firstOrNull { it.contains("Depends:") || it.contains("Unable to locate") }
                    ?.trim()
                    ?: "apt check failed with exit ${check.exitCode}"
                log("skipping optional package $packageName: $reason")
                false
            }
            if (kept.isEmpty()) null else batch.copy(packages = kept)
        }
    }

    private fun simulateInstall(packages: List<String>): CommandResult = runner.run(
        listOf(paths.aptGet.absolutePath, "-s", "--no-install-recommends", "install") + packages,
        paths.environment(),
        paths.home,
        30_000,
    )

    private fun repairBrokenInstalledPackages(): Boolean {
        // Configure first, but let apt remove packages whose dependencies the
        // repositories no longer provide even if a post-install script failed.
        runCommand("dpkg --configure -a", listOf(paths.dpkg.absolutePath, "--configure", "-a"), 0)
        val fix = runCommand(
            "apt-get -f install -y",
            listOf(paths.aptGet.absolutePath, "-f", "install", "-y", "--no-install-recommends"),
            0,
        )
        return fix.succeeded
    }

    private fun removePackagesWithUnavailableDependencies(
        result: CommandResult,
        requested: List<String>,
    ): Boolean {
        val blockers = BROKEN_DEPENDENCY.findAll(result.combined())
            .map { it.groupValues[1] }
            .filterNot { it in requested }
            .distinct()
            .toList()
        if (blockers.isEmpty()) return false
        log("removing packages with unavailable dependencies: ${blockers.joinToString(" ")}")
        val removal = runCommand(
            "apt-get remove ${blockers.joinToString(" ")}",
            listOf(paths.aptGet.absolutePath, "remove", "-y", "--no-install-recommends") + blockers,
            0,
        )
        return removal.succeeded
    }

    private fun hasBrokenInstalledPackages(result: CommandResult): Boolean {
        val text = result.combined()
        return text.contains("held broken packages", ignoreCase = true) ||
            text.contains("unmet dependencies", ignoreCase = true) ||
            text.contains("but it is not installable", ignoreCase = true)
    }

    fun fullUpgrade(): CommandResult {
        val command = fullUpgradeCommand()
        val result = runCommand("apt full-upgrade", command, 0)
        if (result.succeeded) return result
        return CommandResult(
            exitCode = result.exitCode,
            stderr = buildString {
                appendLine("Failing command: ${command.joinToString(" ")}")
                append(termTail())
            },
            timedOut = result.timedOut,
        )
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
        if (!isLinkError(first)) {
            return failure(safe, first, "package install failed.")
        }
        log("apt batch ${safe.name} hit a linker error; upgrading packages before retrying.")
        val upgrade = fullUpgrade()
        if (!upgrade.succeeded) {
            return failure(safe, upgrade, "full upgrade failed; not retrying.", fullUpgradeCommand())
        }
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

    private fun installCommand(batch: AptBatch): List<String> = listOf(
        paths.aptGet.absolutePath,
        "install",
        "-y",
        "--no-install-recommends",
    ) + batch.packages

    private fun aptInstall(batch: AptBatch): CommandResult = runCommand(
        "apt install ${batch.name}",
        installCommand(batch),
        timeoutMs = 0,
    )

    private fun fullUpgradeCommand(): List<String> = listOf(
        paths.aptGet.absolutePath,
        "-y",
        "-o",
        "Dpkg::Options::=--force-confold",
        "full-upgrade",
    )

    private fun isLinkError(result: CommandResult): Boolean {
        val text = result.combined()
        return text.contains("CANNOT LINK EXECUTABLE", ignoreCase = true) ||
            text.contains("cannot locate symbol", ignoreCase = true)
    }

    private fun clean() {
        val result = runCommand("apt-get clean", listOf(paths.aptGet.absolutePath, "clean"), 30_000)
        if (!result.succeeded) log("apt-get clean failed with exit ${result.exitCode}; continuing.")
    }

    private fun failure(
        batch: AptBatch,
        result: CommandResult,
        reason: String,
        command: List<String> = installCommand(batch),
    ): AptInstallResult {
        val message = buildString {
            appendLine("Failing command: ${command.joinToString(" ")}")
            appendLine("Package batch '${batch.name}' failed (exit ${result.exitCode}); $reason")
            append(termTail())
        }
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

    private fun gb(bytes: Long): String =
        String.format(Locale.US, "%.1f GB", bytes.toDouble() / (1024.0 * 1024.0 * 1024.0))

    private companion object {
        const val TERM_TAIL_LINES = 30
        const val OPTIONAL_BATCH = "extras"
        val BROKEN_DEPENDENCY = Regex(
            "(?m)^([A-Za-z0-9][A-Za-z0-9.+_-]*)\\s*:\\s*Depends:.*(?:but it is not installable|but it is not installed)",
        )
    }
}
