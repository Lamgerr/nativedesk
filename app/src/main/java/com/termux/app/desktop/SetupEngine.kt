package com.termux.app.desktop

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

enum class SetupResult {
    SUCCESS,
    FAILED,
    BUSY,
    ALREADY_COMPLETE,
    NO_REQUEST,
}

/**
 * Resumable, idempotent setup state machine. The Android foreground service
 * owns a process death boundary; this class owns the durable state.
 */
class SetupEngine(
    private val paths: DesktopPaths,
    private val runner: CommandRunner,
    private val stateStore: StateStore,
    private val lock: InstallLock,
    private val requestStore: SetupRequestStore,
    private val autostart: AutostartRunner,
    private val freeBytes: () -> Long = { paths.usableSpace() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    private val onProgress: (SetupStep, Float, String) -> Unit = { _, _, _ -> },
) {
    fun run(request: SetupRequest): SetupResult = runLocked(request, SetupStep.entries)

    fun resume(): SetupResult {
        val state = stateStore.load()
        if (state.isComplete) {
            finalizeSideEffects()
            return SetupResult.ALREADY_COMPLETE
        }
        val request = requestStore.read() ?: return SetupResult.NO_REQUEST
        val start = state.step?.let { SetupStep.entries.indexOf(it) }?.coerceAtLeast(0) ?: 0
        val remaining = SetupStep.entries.drop(start).filter { it !in state.completedSteps }
        return runLocked(request, remaining.ifEmpty { SetupStep.entries })
    }

    /** Used by the repair ladder after dpkg/apt repair. */
    fun resumeMissingSteps(): Boolean {
        val request = requestStore.read() ?: return false
        val handle = lock.tryAcquire(now = clock()) ?: return false
        return try {
            val result = runSteps(request, SetupStep.repairSteps)
            result == SetupResult.SUCCESS || result == SetupResult.ALREADY_COMPLETE
        } finally {
            handle.close()
        }
    }

    private fun runLocked(request: SetupRequest, steps: List<SetupStep>): SetupResult {
        val existing = stateStore.load()
        if (existing.isComplete) {
            finalizeSideEffects()
            return SetupResult.ALREADY_COMPLETE
        }
        val handle = lock.tryAcquire(now = clock()) ?: return SetupResult.BUSY
        return try {
            runSteps(request, steps)
        } finally {
            handle.close()
        }
    }

    private fun runSteps(request: SetupRequest, steps: List<SetupStep>): SetupResult {
        var state = stateStore.load()
        if (state.isComplete) {
            finalizeSideEffects()
            return SetupResult.ALREADY_COMPLETE
        }
        paths.ensureDirectories()
        log("setup start: steps=${steps.map { it.key }}")
        val total = steps.size.coerceAtLeast(1)

        var scriptRan = false
        for ((index, step) in steps.withIndex()) {
            if (step in state.completedSteps) {
                onProgress(step, (index + 1f) / total, "${step.title} (already done)")
                continue
            }
            state = stateStore.update {
                it.copy(
                    step = step,
                    status = InstallStatus.RUNNING,
                    exitCode = 0,
                    timestamp = clock(),
                    message = step.title,
                )
            }
            onProgress(step, index.toFloat() / total, step.title)
            log("setup step ${step.key}: ${step.title}")

            val result = when (step) {
                SetupStep.VALIDATE -> validate()
                SetupStep.STORAGE -> checkStorageStep()
                else -> {
                    // The provisioning script is one idempotent, resumable unit.
                    // Run it once and record the remaining milestones as done.
                    if (scriptRan) {
                        log("setup step ${step.key}: covered by the provisioning script")
                        CommandResult(0)
                    } else {
                        scriptRan = true
                        removeDesktopHooks()
                        runShellStep(request, step).also { removeDesktopHooks() }
                    }
                }
            }

            if (!result.succeeded) {
                val detail = result.stderr.ifBlank { result.stdout }.trim().takeLast(2_000)
                stateStore.update {
                    it.copy(
                        step = step,
                        status = InstallStatus.FAILED,
                        exitCode = result.exitCode,
                        timestamp = clock(),
                        message = if (result.timedOut) "Timed out during ${step.title}" else "${step.title} failed",
                    )
                }
                log("setup step ${step.key} failed exit=${result.exitCode} timeout=${result.timedOut}")
                if (detail.isNotEmpty()) log(detail)
                return SetupResult.FAILED
            }

            state = stateStore.update {
                it.copy(
                    step = step,
                    status = if (step == SetupStep.FINALIZE) InstallStatus.COMPLETE else InstallStatus.RUNNING,
                    exitCode = result.exitCode,
                    timestamp = clock(),
                    message = if (step == SetupStep.FINALIZE) "Setup complete" else step.title,
                    completedSteps = (it.completedSteps + step).distinct(),
                )
            }
            onProgress(step, (index + 1f) / total, step.title)
            log("setup step ${step.key} complete")
        }

        if (state.isComplete) {
            finalizeSideEffects()
            onProgress(SetupStep.FINALIZE, 1f, "Complete")
        }
        return if (state.isComplete) SetupResult.SUCCESS else SetupResult.FAILED
    }

    private fun finalizeSideEffects() {
        paths.autostartEnabled.parentFile?.mkdirs()
        if (!paths.autostartEnabled.exists()) paths.autostartEnabled.writeText("enabled\n")
        paths.provisionedMarker.parentFile?.mkdirs()
        if (!paths.provisionedMarker.exists()) paths.provisionedMarker.writeText("complete\n")
        autostart.runAll()
    }

    private fun validate(): CommandResult {
        val shell = if (paths.bash.isFile) paths.bash.absolutePath else "/system/bin/sh"
        return runner.run(
            listOf(shell, "-lc", "command -v bash >/dev/null 2>&1 && command -v apt >/dev/null 2>&1 && command -v dpkg >/dev/null 2>&1"),
            paths.environment(),
            paths.home,
            5_000,
        )
    }

    private fun checkStorageStep(): CommandResult {
        val storage = checkStorage(freeBytes(), StorageRequirements.SETUP_REQUIRED_BYTES)
        return if (storage.ok) {
            CommandResult(0, stdout = storage.message)
        } else {
            CommandResult(1, stderr = storage.message)
        }
    }

    /** Removes desktop launch hooks so only the app's state machine can start X. */
    private fun removeDesktopHooks() {
        val markers = listOf("tx11start", "termux-x11", "startxfce4", "de_on_startup")
        for (name in listOf(".bashrc", ".profile", ".bash_profile", ".zshrc")) {
            val file = File(paths.home, name)
            if (!file.isFile) continue
            val lines = runCatching { file.readLines() }.getOrNull() ?: continue
            val kept = lines.filterNot { line -> markers.any { line.contains(it) } }
            if (kept.size != lines.size) {
                runCatching { file.writeText(kept.joinToString("\n").trimEnd() + "\n") }
                log("removed desktop autostart hooks from $name")
            }
        }
    }

    private fun runShellStep(request: SetupRequest, step: SetupStep): CommandResult {
        if (!paths.bash.isFile) return CommandResult(127, stderr = "Termux bash is missing")
        val script = File(request.scriptPath)
        if (!script.isFile) return CommandResult(127, stderr = "Setup script is missing: ${request.scriptPath}")
        val environment = paths.environment(
            request.environment + mapOf(
                "NATIVEDESK_STAGE" to step.key,
                "NATIVEDESK_ASSET_DIR" to paths.stateDir.absolutePath,
                "NATIVEDESK_PACKAGES_FILE" to paths.packages.absolutePath,
                "NATIVEDESK_LOG" to paths.setupLog.absolutePath,
                "de_on_startup" to "n",
            ),
        )
        val command = listOf(paths.bash.absolutePath, script.absolutePath)
        log("$ ${command.joinToString(" ")}")
        val streamed = AtomicBoolean(false)
        val result = runner.runStreaming(
            command = command,
            environment = environment,
            workingDirectory = paths.home,
            timeoutMs = 0L,
            onLine = { line ->
                streamed.set(true)
                log(line)
            },
        )
        // Fake runners and any runner without streaming support still need
        // their captured output in the console.
        if (!streamed.get()) {
            if (result.stdout.isNotEmpty()) log(result.stdout.trimEnd())
            if (result.stderr.isNotEmpty()) log(result.stderr.trimEnd())
        }
        return result
    }

    private fun log(message: String) {
        DesktopLog.append(paths.setupLog, message)
        this.log.invoke(message)
    }
}
