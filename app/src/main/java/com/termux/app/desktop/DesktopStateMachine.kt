package com.termux.app.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Small, single-mutex state machine for the desktop lifecycle. */
class DesktopStateMachine {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(DesktopState())
    val state: StateFlow<DesktopState> = _state.asStateFlow()

    suspend fun transition(
        to: DesktopPhase,
        message: String,
        failingCheck: String? = null,
        timings: Map<String, Long> = emptyMap(),
        software: Boolean = false,
        thermal: Int = 0,
        frameRate: Int = -1,
    ): DesktopState = mutex.withLock {
        val next = DesktopState(
            status = to,
            message = message,
            failingCheck = failingCheck,
            timings = timings,
            softwareRendering = software,
            thermalStatus = thermal,
            frameRate = if (frameRate >= 0) frameRate else _state.value.frameRate,
            needsUserAction = to == DesktopPhase.FAILED,
        )
        _state.value = next
        next
    }

    fun current(): DesktopState = _state.value
}
