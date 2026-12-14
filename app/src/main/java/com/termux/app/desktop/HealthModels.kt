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


/** Durable repair ladder position, so a process death resumes at the next rung. */
data class RepairState(
    val schema: Int = 1,
    val rungIndex: Int = 0,
    val failingCheck: String? = null,
    val attempts: Int = 0,
    val timestamp: Long = 0L,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "schema" to schema,
        "rungIndex" to rungIndex,
        "failingCheck" to failingCheck,
        "attempts" to attempts,
        "timestamp" to timestamp,
    )

    companion object {
        fun fromMap(raw: Map<String, Any?>): RepairState = RepairState(
            schema = MiniJson.int(raw["schema"], 1),
            rungIndex = MiniJson.int(raw["rungIndex"]).coerceAtLeast(0),
            failingCheck = MiniJson.string(raw["failingCheck"]).ifBlank { null },
            attempts = MiniJson.int(raw["attempts"]).coerceAtLeast(0),
            timestamp = MiniJson.long(raw["timestamp"]),
        )
    }
}

class RepairStateStore(private val file: File) {
    @Synchronized
    fun load(): RepairState {
        if (!file.isFile) return RepairState()
        return runCatching { RepairState.fromMap(MiniJson.objectOrEmpty(MiniJson.parse(file.readText()))) }
            .getOrDefault(RepairState())
    }

    @Synchronized
    fun save(state: RepairState) {
        val parent = file.parentFile ?: return
        if (!parent.isDirectory && !parent.mkdirs()) return
        val payload = MiniJson.stringify(state.toMap())
        val temp = runCatching { File.createTempFile("repair-", ".tmp", parent) }.getOrNull() ?: return
        try {
            temp.writeText(payload)
            if (!temp.renameTo(file)) file.writeText(payload)
        } catch (_: Throwable) {
        } finally {
            temp.delete()
        }
    }

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }
}
