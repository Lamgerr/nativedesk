package com.termux.app.desktop

import java.io.File

class FakeCommandRunner(
    private val handler: (List<String>, Map<String, String>) -> CommandResult = { _, _ -> CommandResult(0) },
) : CommandRunner {
    data class Call(val command: List<String>, val environment: Map<String, String>)

    val calls = mutableListOf<Call>()

    override fun run(
        command: List<String>,
        environment: Map<String, String>,
        workingDirectory: File?,
        timeoutMs: Long,
    ): CommandResult {
        calls += Call(command, environment)
        return handler(command, environment)
    }

    fun scripts(): List<String> = calls.map { it.command.lastOrNull().orEmpty() }

    fun environments(): List<Map<String, String>> = calls.map { it.environment }
}
