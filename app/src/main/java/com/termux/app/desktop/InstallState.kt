package com.termux.app.desktop

import java.io.File

const val INSTALL_STATE_SCHEMA = 1

enum class InstallStatus(val key: String) {
    IDLE("idle"),
    RUNNING("running"),
    COMPLETE("complete"),
    FAILED("failed"),
    PAUSED("paused");

    companion object {
        fun fromKey(key: String): InstallStatus =
            entries.firstOrNull { it.key == key } ?: IDLE
    }
}

/**
 * Ordered setup milestones. The provisioning script runs once at the first
 * shell milestone and is itself idempotent, so a restart re-runs it safely.
 */
enum class SetupStep(val key: String, val title: String) {
    VALIDATE("validate", "Checking Termux"),
    STORAGE("storage", "Checking storage"),
    CHECK("check", "Refreshing packages"),
    UPGRADE("upgrade", "Upgrading packages"),
    BASE("base", "Installing base system"),
    DESKTOP("desktop", "Installing desktop"),
    EXTRAS("extras", "Installing apps"),
    CONFIGURE("configure", "Configuring desktop"),
    VERIFY("verify", "Verifying desktop"),
    FINALIZE("finalize", "Finishing setup");

    companion object {
        fun fromKey(key: String?): SetupStep? = entries.firstOrNull { it.key == key }
    }
}

data class InstallState(
    val schema: Int = INSTALL_STATE_SCHEMA,
    val step: SetupStep? = null,
    val status: InstallStatus = InstallStatus.IDLE,
    val exitCode: Int = 0,
    val timestamp: Long = 0L,
    val message: String = "",
    val completedSteps: List<SetupStep> = emptyList(),
) {
    val isComplete: Boolean
        get() = status == InstallStatus.COMPLETE && completedSteps.contains(SetupStep.FINALIZE)

    fun nextStep(): SetupStep? =
        SetupStep.entries.firstOrNull { it !in completedSteps }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "schema" to schema,
        "step" to (step?.key ?: ""),
        "status" to status.key,
        "exitCode" to exitCode,
        "timestamp" to timestamp,
        "message" to message,
        "completedSteps" to completedSteps.map { it.key },
    )

    companion object {
        /** Migrates older state files before they are parsed. */
        fun migrate(raw: Map<String, Any?>, fromSchema: Int): Map<String, Any?> {
            require(fromSchema <= INSTALL_STATE_SCHEMA) {
                "state.json schema $fromSchema is newer than this app ($INSTALL_STATE_SCHEMA)"
            }
            var migrated = raw
            var version = fromSchema.coerceAtLeast(0)
            while (version < INSTALL_STATE_SCHEMA) {
                migrated = when (version) {
                    0 -> migrated + ("schema" to 1)
                    else -> migrated + ("schema" to version + 1)
                }
                version++
            }
            return migrated
        }

        fun fromMap(raw: Map<String, Any?>): InstallState {
            val schema = MiniJson.int(raw["schema"], INSTALL_STATE_SCHEMA)
            val migrated = migrate(raw, schema)
            val completed = MiniJson.listOrEmpty(migrated["completedSteps"])
                .mapNotNull { SetupStep.fromKey(MiniJson.string(it)) }
                .distinct()
            return InstallState(
                schema = INSTALL_STATE_SCHEMA,
                step = SetupStep.fromKey(MiniJson.string(migrated["step"])),
                status = InstallStatus.fromKey(MiniJson.string(migrated["status"], InstallStatus.IDLE.key)),
                exitCode = MiniJson.int(migrated["exitCode"]),
                timestamp = MiniJson.long(migrated["timestamp"]),
                message = MiniJson.string(migrated["message"]),
                completedSteps = completed,
            )
        }
    }
}

/** Atomic, schema-versioned state.json store. */
class StateStore(private val file: File) {
    @Volatile private var cached: InstallState? = null

    @Synchronized
    fun load(): InstallState {
        val state = if (!file.isFile) {
            InstallState()
        } else {
            try {
                val parsed = MiniJson.parse(file.readText())
                InstallState.fromMap(MiniJson.objectOrEmpty(parsed))
            } catch (throwable: Throwable) {
                // A corrupt state file must never crash the app. Treat it as a
                // fresh, resumable state and let the next write repair it.
                InstallState(status = InstallStatus.FAILED, message = "Unreadable state: ${throwable.message}")
            }
        }
        cached = state
        return state
    }

    /** Last state loaded on a background thread; never touches the disk. */
    fun peek(): InstallState = cached ?: InstallState()

    @Synchronized
    fun save(state: InstallState) {
        val parent = file.parentFile ?: return
        if (!parent.isDirectory && !parent.mkdirs()) return
        val payload = MiniJson.stringify(state.toMap())
        // A unique temp file per write matters: setup, the supervisor and the
        // session service each own a StateStore for the same state.json. A
        // shared state.json.tmp let one writer rename/delete the file another
        // was reading, which crashed setup with ENOENT.
        val temp = runCatching { File.createTempFile(file.name + ".", ".tmp", parent) }.getOrNull()
        if (temp == null) {
            runCatching { file.writeText(payload) }
            cached = state
            return
        }
        try {
            temp.writeText(payload)
            if (!temp.renameTo(file)) file.writeText(payload)
        } catch (_: Throwable) {
            // A full or read-only filesystem must not crash setup or the service.
        } finally {
            temp.delete()
        }
        cached = state
    }

    @Synchronized
    fun update(block: (InstallState) -> InstallState): InstallState {
        val next = block(load())
        save(next)
        return next
    }
}
