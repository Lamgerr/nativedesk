package com.termux.app.desktop

import java.io.File

class FakeRunningProcess(
    private var exits: Boolean = false,
    private var code: Int? = null,
    private val tail: String = "",
) : RunningProcess {
    var destroyed = false
        private set

    override fun waitFor(timeoutMs: Long): Boolean {
        if (exits && code == null) code = 0
        return exits
    }

    override fun exitCode(): Int? = code

    override fun stderrTail(): String = tail

    override fun destroy() {
        destroyed = true
        code = -1
    }
}

class FakeCommandRunner(
    private val handler: (List<String>, Map<String, String>) -> CommandResult = { _, _ -> CommandResult(0) },
    private val startHandler: (List<String>, Map<String, String>) -> RunningProcess? = { _, _ -> FakeRunningProcess(exits = false) },
) : CommandRunner {
    data class Call(val command: List<String>, val environment: Map<String, String>)

    val calls = mutableListOf<Call>()
    val starts = mutableListOf<Call>()

    override fun run(
        command: List<String>,
        environment: Map<String, String>,
        workingDirectory: File?,
        timeoutMs: Long,
    ): CommandResult {
        calls += Call(command, environment)
        return handler(command, environment)
    }

    override fun start(
        command: List<String>,
        environment: Map<String, String>,
        workingDirectory: File?,
    ): RunningProcess? {
        starts += Call(command, environment)
        return startHandler(command, environment)
    }

    fun scripts(): List<String> = calls.map { it.command.lastOrNull().orEmpty() }

    fun environments(): List<Map<String, String>> = calls.map { it.environment }
}
