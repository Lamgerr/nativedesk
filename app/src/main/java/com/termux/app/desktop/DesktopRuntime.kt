package com.termux.app.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-local bridge between the desktop service and the UI. The service is
 * the only writer; activities read the StateFlow and report surface lifecycle.
 */
object DesktopRuntime {
    val surfaceMonitor: SurfaceMonitor = InMemorySurfaceMonitor()

    private val _health = MutableStateFlow(
        DesktopHealthState(
            status = HealthStatus.DOWN,
            message = "Desktop has not been checked yet.",
        ),
    )
    val health: StateFlow<DesktopHealthState> = _health.asStateFlow()

    @Synchronized
    fun publish(state: DesktopHealthState) {
        _health.value = state
    }

    fun attachSurface() = surfaceMonitor.attach()
    fun detachSurface() = surfaceMonitor.detach()
    fun onFrame() = surfaceMonitor.onFrame()
}
