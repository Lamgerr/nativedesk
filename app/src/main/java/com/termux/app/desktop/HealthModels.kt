package com.termux.app.desktop

import java.io.File

enum class CheckId(val key: String, val title: String) {
    PREFIX("prefix", "Termux and storage"),
    PACKAGES("packages", "Installed packages"),
    DISPLAY("display", "Display server"),
    SESSION("session", "Desktop session"),
    AUDIO_KEYRING("audio_keyring", "Audio and keyring"),
    RENDERING("rendering", "Graphics"),
    SURFACE("surface", "Display surface");

    companion object {
        fun fromKey(key: String): CheckId? = entries.firstOrNull { it.key == key }
    }
}

enum class CheckStatus(val key: String) {
    PASS("pass"),
    WARN("warn"),
    FAIL("fail"),
    SKIP("skip");

    companion object {
        fun fromKey(key: String): CheckStatus =
            entries.firstOrNull { it.key == key } ?: SKIP
    }
}

data class CheckResult(
    val id: CheckId,
    val status: CheckStatus,
    val detail: String = "",
    val timedOut: Boolean = false,
)

enum class HealthStatus(val key: String, val exitCode: Int) {
    HEALTHY("healthy", 0),
    DEGRADED("degraded", 1),
    DOWN("down", 2),
    REPAIRING("repairing", 1),
    FAILED("failed", 2);

    companion object {
        fun fromKey(key: String): HealthStatus =
            entries.firstOrNull { it.key == key } ?: DOWN
    }
}

data class HealthReport(
    val status: HealthStatus,
    val checks: List<CheckResult>,
    val failingCheck: CheckId? = null,
    val timestamp: Long = 0L,
    val softwareRendering: Boolean = false,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "status" to status.key,
        "timestamp" to timestamp,
        "softwareRendering" to softwareRendering,
        "failingCheck" to (failingCheck?.key ?: ""),
        "checks" to checks.map {
            linkedMapOf(
                "id" to it.id.key,
                "status" to it.status.key,
                "detail" to it.detail,
                "timedOut" to it.timedOut,
            )
        },
    )

    companion object {
        fun fromMap(raw: Map<String, Any?>): HealthReport {
            val checks = MiniJson.listOrEmpty(raw["checks"]).mapNotNull { item ->
                val map = MiniJson.objectOrEmpty(item)
                val id = CheckId.fromKey(MiniJson.string(map["id"])) ?: return@mapNotNull null
                CheckResult(
                    id = id,
                    status = CheckStatus.fromKey(MiniJson.string(map["status"])),
                    detail = MiniJson.string(map["detail"]),
                    timedOut = MiniJson.boolean(map["timedOut"]),
                )
            }
            return HealthReport(
                status = HealthStatus.fromKey(MiniJson.string(raw["status"])),
                checks = checks,
                failingCheck = CheckId.fromKey(MiniJson.string(raw["failingCheck"])),
                timestamp = MiniJson.long(raw["timestamp"]),
                softwareRendering = MiniJson.boolean(raw["softwareRendering"]),
            )
        }
    }
}

data class DesktopHealthState(
    val status: HealthStatus = HealthStatus.DOWN,
    val report: HealthReport? = null,
    val message: String = "Desktop has not been checked yet.",
    val safeMode: Boolean = false,
    val repairAttempts: Int = 0,
    val lastRepairAt: Long = 0L,
    val needsUserAction: Boolean = false,
) {
    val statusColorHint: String
        get() = when (status) {
            HealthStatus.HEALTHY -> "green"
            HealthStatus.DEGRADED, HealthStatus.REPAIRING -> "amber"
            HealthStatus.DOWN, HealthStatus.FAILED -> "red"
        }

    val failingCheckTitle: String?
        get() = report?.failingCheck?.title
}

/** Atomic health.json writer. */
class HealthStore(private val file: File) {
    @Synchronized
    fun save(report: HealthReport) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(MiniJson.stringify(report.toMap()))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    fun load(): HealthReport? {
        if (!file.isFile) return null
        return try {
            HealthReport.fromMap(MiniJson.objectOrEmpty(MiniJson.parse(file.readText())))
        } catch (_: Throwable) {
            null
        }
    }
}

/** Last surface attach/frame information, also consumed by nativedesk-health.sh. */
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
        file.writeText(MiniJson.stringify(mapOf("attached" to attached, "frameAt" to frameAt)))
    }
}
