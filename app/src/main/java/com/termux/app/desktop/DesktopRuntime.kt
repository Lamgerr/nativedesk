package com.termux.app.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-local bridge between the desktop service and the UI. */
object DesktopRuntime {
    val surfaceMonitor: SurfaceMonitor = InMemorySurfaceMonitor()

    private val _state = MutableStateFlow(DesktopState())
    val state: StateFlow<DesktopState> = _state.asStateFlow()
    val health: StateFlow<DesktopState> get() = state

    private val _frameRate = MutableStateFlow(0)
    val frameRate: StateFlow<Int> = _frameRate.asStateFlow()

    private val _diagnostics = MutableStateFlow(Diagnostics())
    val diagnostics: StateFlow<Diagnostics> = _diagnostics.asStateFlow()

    @Synchronized
    fun publish(state: DesktopState) {
        _state.value = state
    }

    @Synchronized
    fun publishDiagnostics(diagnostics: Diagnostics) {
        _diagnostics.value = diagnostics
    }

    fun attachSurface() = surfaceMonitor.attach()
    fun detachSurface() = surfaceMonitor.detach()
    fun onFrame() = surfaceMonitor.onFrame()

    @Synchronized
    fun publishFrameRate(framesPerSecond: Int) {
        _frameRate.value = framesPerSecond.coerceIn(0, 240)
    }
}
