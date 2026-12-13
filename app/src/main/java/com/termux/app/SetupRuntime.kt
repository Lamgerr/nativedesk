package com.termux.app

import com.termux.app.desktop.InstallStatus
import com.termux.app.desktop.SetupStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ConsoleStyle { Normal, Primary, Dim, Ok, Error }

data class ConsoleLine(val text: String, val style: ConsoleStyle = ConsoleStyle.Normal)

data class SetupSnapshot(
    val status: InstallStatus = InstallStatus.IDLE,
    val step: SetupStep? = null,
    val fraction: Float = 0f,
    val message: String = "",
    val lines: List<ConsoleLine> = emptyList(),
)

/**
 * In-process progress channel for the setup foreground service. The activity
 * may be destroyed and recreated; the service and this snapshot survive it.
 */
object SetupRuntime {
    private val _snapshot = MutableStateFlow(SetupSnapshot())
    val snapshot: StateFlow<SetupSnapshot> = _snapshot.asStateFlow()

    @Synchronized
    fun reset() {
        _snapshot.value = SetupSnapshot(status = InstallStatus.RUNNING, message = "Starting setup")
    }

    @Synchronized
    fun line(text: String, style: ConsoleStyle = ConsoleStyle.Normal) {
        if (text.isBlank()) return
        _snapshot.update { it.copy(lines = (it.lines + ConsoleLine(text.take(2_000), style)).takeLast(2_000)) }
    }

    @Synchronized
    fun progress(step: SetupStep?, fraction: Float, message: String) {
        _snapshot.update {
            it.copy(step = step, fraction = fraction.coerceIn(0f, 1f), message = message)
        }
    }

    @Synchronized
    fun status(status: InstallStatus, message: String) {
        _snapshot.update { it.copy(status = status, message = message) }
    }
}
