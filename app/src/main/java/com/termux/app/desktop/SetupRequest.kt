package com.termux.app.desktop

import java.io.File

data class SetupRequest(
    val scriptPath: String,
    val environment: Map<String, String> = emptyMap(),
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "scriptPath" to scriptPath,
        "environment" to environment,
    )

    companion object {
        fun fromMap(raw: Map<String, Any?>): SetupRequest? {
            val script = MiniJson.string(raw["scriptPath"])
            if (script.isBlank()) return null
            val env = MiniJson.objectOrEmpty(raw["environment"]).entries
                .associate { it.key to MiniJson.string(it.value) }
            return SetupRequest(script, env)
        }
    }
}

class SetupRequestStore(private val file: File) {
    fun write(request: SetupRequest) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(MiniJson.stringify(request.toMap()))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    fun read(): SetupRequest? {
        if (!file.isFile) return null
        return try {
            SetupRequest.fromMap(MiniJson.objectOrEmpty(MiniJson.parse(file.readText())))
        } catch (_: Throwable) {
            null
        }
    }

    fun exists(): Boolean = file.isFile && read() != null

    fun clear() {
        file.delete()
    }
}
