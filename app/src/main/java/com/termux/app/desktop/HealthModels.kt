package com.termux.app.desktop

import java.io.File

/** The only desktop lifecycle states. */
enum class DesktopPhase(val key: String, val exitCode: Int) {
    STOPPED("stopped", 2),
    STARTING("starting", 1),
    RUNNING("running", 0),
    DEGRADED("degraded", 1),
    STOPPING("stopping", 1),
    FAILED("failed", 2);

    companion object {
        fun fromKey(key: String): DesktopPhase = entries.firstOrNull { it.key == key } ?: STOPPED
    }
}

data class DesktopState(
    val status: DesktopPhase = DesktopPhase.STOPPED,
    val message: String = "Desktop is stopped.",
    val failingCheck: String? = null,
    val timings: Map<String, Long> = emptyMap(),
    val softwareRendering: Boolean = false,
    val thermalStatus: Int = 0,
    val frameRate: Int = 0,
    val needsUserAction: Boolean = false,
) {
    val statusColorHint: String
        get() = when (status) {
            DesktopPhase.RUNNING -> "green"
            DesktopPhase.STARTING, DesktopPhase.DEGRADED, DesktopPhase.STOPPING, DesktopPhase.STOPPED -> "amber"
            DesktopPhase.FAILED -> "red"
        }

    val failingCheckTitle: String? get() = failingCheck
}

/** Compatibility name used by the existing UI. */
typealias DesktopHealthState = DesktopState

/** Last surface attach/frame information, also consumed by diagnostics. */
interface SurfaceMonitor {
    fun isAttached(): Boolean
    fun lastFrameAt(): Long
    fun attach()
    fun detach()
    fun onFrame(at: Long = System.currentTimeMillis())
}

class InMemorySurfaceMonitor(private val clock: () -> Long = System::currentTimeMillis) : SurfaceMonitor {
    @Volatile private var attached = false
    @Volatile private var lastFrame = 0L

    override fun isAttached(): Boolean = attached
    override fun lastFrameAt(): Long = lastFrame
    override fun attach() {
        attached = true
        lastFrame = clock()
    }

    override fun detach() {
        attached = false
    }

    override fun onFrame(at: Long) {
        lastFrame = at
    }
}

class SurfaceStateStore(private val file: File) {
    fun write(attached: Boolean, frameAt: Long) {
        file.parentFile?.mkdirs()
        file.writeText("{\"attached\":$attached,\"frameAt\":$frameAt}")
    }
}
