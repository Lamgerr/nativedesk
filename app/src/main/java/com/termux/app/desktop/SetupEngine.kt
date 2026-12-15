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
    private val apt by lazy { AptInstaller(paths, runner, ::log, freeBytes) }

    fun run(request: SetupRequest): SetupResult = runLocked(request, SetupStep.entries)

    fun resume(): SetupResult {
        val state = stateStore.load()
        val request = requestStore.read()
        if (state.isComplete) {
            val handle = lock.tryAcquire(now = clock()) ?: return SetupResult.BUSY
            try {
                finalizeSideEffects(request)
            } finally {
                handle.close()
            }
            return SetupResult.ALREADY_COMPLETE
        }
        request ?: return SetupResult.NO_REQUEST
        val start = state.step?.let { SetupStep.entries.indexOf(it) }?.coerceAtLeast(0) ?: 0
        val remaining = SetupStep.entries.drop(start).filter { it !in state.completedSteps }
        return runLocked(request, remaining.ifEmpty { SetupStep.entries })
    }

    private fun runLocked(request: SetupRequest, steps: List<SetupStep>): SetupResult {
        val existing = stateStore.load()
        if (existing.isComplete) {
            val handle = lock.tryAcquire(now = clock()) ?: return SetupResult.BUSY
            try {
                finalizeSideEffects(requestStore.read())
            } finally {
                handle.close()
            }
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
            finalizeSideEffects(request)
            return SetupResult.ALREADY_COMPLETE
        }
        paths.ensureDirectories()
        // A previous setup run may have died between the final stage and the
        // marker write. Keep the gate closed until this run reaches finalize.
        paths.installComplete.delete()
        paths.finalizeDone.delete()
        // A resumed or failed run must never leave a shell hook that starts X
        // outside this state machine.
        removeDesktopHooks()
        log("setup start: steps=${steps.map { it.key }}")
        val total = steps.size.coerceAtLeast(1)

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
                SetupStep.CHECK -> preparePackagePlan(request, step)
                SetupStep.UPGRADE -> apt.fullUpgrade()
                SetupStep.BASE -> installBatch(request, step, 0)
                SetupStep.DESKTOP -> installBatch(request, step, 1)
                SetupStep.EXTRAS -> installBatch(request, step, 2)
                SetupStep.CONFIGURE -> {
                    removeDesktopHooks()
                    runShellStep(request, step, mapOf("NATIVEDESK_SKIP_PACKAGES" to "1"))
                        .also { removeDesktopHooks() }
                }
                SetupStep.VERIFY -> verifyInteractiveShells()
                SetupStep.FINALIZE -> CommandResult(0)
            }

            if (!result.succeeded) {
                val detail = result.stderr.ifBlank { result.stdout }.trim().takeLast(8_000)
                val summary = detail.lineSequence().firstOrNull { it.isNotBlank() }
                    ?.take(200)
                    ?: "${step.title} failed."
                stateStore.update {
                    it.copy(
                        step = step,
                        status = InstallStatus.FAILED,
                        exitCode = result.exitCode,
                        timestamp = clock(),
                        message = if (result.timedOut) "Timed out during ${step.title}" else summary,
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
            finalizeSideEffects(request)
            onProgress(SetupStep.FINALIZE, 1f, "Complete")
        }
        return if (state.isComplete) SetupResult.SUCCESS else SetupResult.FAILED
    }

    private fun finalizeSideEffects(request: SetupRequest?) {
        paths.ensureDirectories()
        // This marker is the desktop gate. It is written here, after every
        // stage exited 0, and never by the configure script.
        val marked = runCatching { paths.installComplete.writeText("complete\n") }
            .onFailure { log("could not write the install-complete marker: ${it.message}") }
            .isSuccess
        if (!marked) return
        if (paths.finalizeDone.isFile && paths.autostartEnabled.isFile) return
        paths.provisionedMarker.parentFile?.mkdirs()
        if (!paths.provisionedMarker.exists()) paths.provisionedMarker.writeText("complete\n")
        runCatching { installShellStartup(request) }
            .onFailure { log("shell startup hook failed: ${it.message}") }
        // Autostart is the last gate: verification already passed and the
        // startup hook is installed. Nothing may run scripts before this.
        paths.autostartEnabled.parentFile?.mkdirs()
        if (!paths.autostartEnabled.exists()) paths.autostartEnabled.writeText("enabled\n")
        runCatching { autostart.runAll() }
            .onFailure { log("autostart scripts failed: ${it.message}") }
        runCatching { paths.finalizeDone.writeText("complete\n") }
            .onFailure { log("could not write the finalize-complete marker: ${it.message}") }
    }

    /**
     * Startup hooks and the login shell are finalize-only. During install no rc
     * file may launch the desktop, and the marker above must already exist.
     */
    private fun installShellStartup(request: SetupRequest?) {
        val requested = request?.environment?.get("chosen_shell_name")
            ?: profileValue("chosen_shell_name")
            ?: "bash"
        val shell = when (requested) {
            "zsh" -> "zsh"
            else -> "bash"
        }
        val rc = File(paths.home, if (shell == "zsh") ".zshrc" else ".bashrc")
        val asset = File(paths.stateDir, if (shell == "zsh") "startup-zshrc" else "startup-bashrc")
        val assetText = runCatching { if (asset.isFile) asset.readText() else null }.getOrNull()
        if (assetText != null) {
            val existing = runCatching { rc.readText() }.getOrDefault("")
            val cleaned = existing.replace(
                Regex("(?s)\\n?# >>> NativeDesk shell startup >>>.*?# <<< NativeDesk shell startup <<<\\n?"),
                "\n",
            )
            val block = "\n# >>> NativeDesk shell startup >>>\n" +
                assetText.trimEnd() +
                "\n# <<< NativeDesk shell startup <<<\n"
            runCatching {
                rc.parentFile?.mkdirs()
                rc.writeText(cleaned.trimEnd() + block)
            }.onFailure { log("could not install the $shell startup hook: ${it.message}") }
        }
        if (!paths.bash.isFile) return
        val script = "mkdir -p \"\$HOME/.termux\"; " +
            "rm -f \"\$HOME/.termux/shell\"; " +
            "ln -s \"\$PREFIX/bin/$shell\" \"\$HOME/.termux/shell\" 2>/dev/null || true; " +
            "chsh -s $shell >/dev/null 2>&1 || true"
        runner.run(
            listOf(paths.bash.absolutePath, "-c", script),
            paths.environment(),
            paths.home,
            10_000,
        )
    }

    private fun profileValue(key: String): String? {
        if (!paths.profile.isFile) return null
        return runCatching {
            paths.profile.readLines()
                .firstOrNull { it.startsWith("$key=") }
                ?.substringAfter("=")
                ?.trim()
                ?.trim('"')
        }.getOrNull()
    }

    private fun validate(): CommandResult {
        val shell = if (paths.bash.isFile) paths.bash.absolutePath else "/system/bin/sh"
        return runner.run(
            listOf(shell, "-c", "command -v bash >/dev/null 2>&1 && command -v apt >/dev/null 2>&1 && command -v dpkg >/dev/null 2>&1"),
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

    /**
     * A broken rc file must be caught before setup is complete. zsh is checked
     * first; if it cannot start, the login shell is switched to bash and bash
     * is checked before setup may finish.
     */
    private fun verifyInteractiveShells(): CommandResult {
        val zsh = verifyInteractiveShell("zsh")
        if (!zsh.succeeded || zsh.timedOut) {
            log("zsh interactive startup failed; switching the login shell to bash")
            log(zsh.stderr.ifBlank { zsh.stdout }.trim().takeLast(2_000))
            switchDefaultShellToBash()
        }
        val bash = verifyInteractiveShell("bash")
        if (!bash.succeeded || bash.timedOut) {
            log("bash interactive startup failed")
            log(bash.stderr.ifBlank { bash.stdout }.trim().takeLast(2_000))
            return bash
        }
        return if (zsh.succeeded && !zsh.timedOut) {
            CommandResult(0, stdout = "Interactive shells start")
        } else {
            CommandResult(0, stdout = "zsh failed; bash is now the login shell")
        }
    }

    private fun verifyInteractiveShell(shell: String): CommandResult {
        // -i sources the user's rc files, so a blocking startup hook is caught
        // before setup can be marked complete.
        val check = "$shell -ic 'echo ok'"
        val script = "command -v $shell >/dev/null 2>&1 || exit 127; $check >/dev/null 2>&1 || exit 1"
        return runner.run(
            listOf(paths.bash.absolutePath, "-c", script),
            paths.environment(),
            paths.home,
            20_000,
        )
    }

    private fun switchDefaultShellToBash() {
        val script = "mkdir -p \"\$HOME/.termux\"; " +
            "rm -f \"\$HOME/.termux/shell\"; " +
            "ln -s ${quote(paths.bash.absolutePath)} \"\$HOME/.termux/shell\" 2>/dev/null || true; " +
            "chsh -s bash >/dev/null 2>&1 || true"
        runner.run(
            listOf(paths.bash.absolutePath, "-c", script),
            paths.environment(),
            paths.home,
            10_000,
        )
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Removes desktop launch hooks so only the app's state machine can start X. */
    private fun removeDesktopHooks() {
        val markers = listOf("tx11start", "termux-x11", "nd-x11", "startxfce4", "xfce4-session", "nd-session", "de_on_startup")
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

    private fun preparePackagePlan(request: SetupRequest, step: SetupStep): CommandResult {
        val result = runShellStep(
            request,
            step,
            mapOf("NATIVEDESK_PLAN_ONLY" to "1"),
        )
        if (!result.succeeded) return result
        val batches = AptPlan.parse(result.combined())
        AptPlan.write(paths.aptPlanFile, batches)
        if (batches.isEmpty()) {
            log("No package batches were emitted; continuing without an apt transaction.")
            return CommandResult(0)
        }
        log("apt plan: ${batches.joinToString { "${it.name}=${it.packages.size}" }}")
        val preflight = apt.preflight(batches)
        preflight.batches?.let { adjusted ->
            if (adjusted != batches) {
                AptPlan.write(paths.aptPlanFile, adjusted)
                log("apt plan adjusted: ${adjusted.joinToString { "${it.name}=${it.packages.size}" }}")
            }
        }
        return if (preflight.ok) {
            CommandResult(0, stdout = preflight.message)
        } else {
            CommandResult(1, stderr = preflight.message)
        }
    }

    private fun installBatch(request: SetupRequest, step: SetupStep, index: Int): CommandResult {
        if (!paths.aptPlanFile.isFile) {
            val prepared = preparePackagePlan(request, step)
            if (!prepared.succeeded) return prepared
        }
        val batch = AptPlan.read(paths.aptPlanFile).getOrNull(index) ?: return CommandResult(0)
        val result = apt.installBatch(batch)
        return if (result.ok) {
            CommandResult(0, stdout = result.message)
        } else {
            CommandResult(result.exitCode.coerceAtLeast(1), stderr = result.message)
        }
    }

    private fun runShellStep(
        request: SetupRequest,
        step: SetupStep,
        extraEnvironment: Map<String, String> = emptyMap(),
    ): CommandResult {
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
            ) + extraEnvironment,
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
