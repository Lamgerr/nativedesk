package com.termux.app.desktop

object StorageRequirements {
    /** A desktop install is several GB; require headroom before touching apt. */
    const val SETUP_REQUIRED_BYTES: Long = 5L * 1024L * 1024L * 1024L
    /** Below this the desktop cannot reliably unpack updates. */
    const val LOW_SPACE_BYTES: Long = 500L * 1024L * 1024L
}

data class StorageCheckResult(
    val freeBytes: Long,
    val requiredBytes: Long,
    val ok: Boolean,
    val low: Boolean,
    val message: String,
)

fun checkStorage(
    freeBytes: Long,
    requiredBytes: Long = StorageRequirements.SETUP_REQUIRED_BYTES,
): StorageCheckResult {
    val ok = freeBytes >= requiredBytes
    val low = freeBytes < StorageRequirements.LOW_SPACE_BYTES
    val message = when {
        !ok -> "NativeDesk needs at least ${formatBytes(requiredBytes)} free storage. " +
            "Only ${formatBytes(freeBytes)} is available. Free space and try again."
        low -> "Storage is very low (${formatBytes(freeBytes)} free). Free at least " +
            "${formatBytes(StorageRequirements.LOW_SPACE_BYTES)} before opening the desktop."
        else -> "${formatBytes(freeBytes)} free. " +
            "NativeDesk needs at least ${formatBytes(requiredBytes)} to install."
    }
    return StorageCheckResult(freeBytes, requiredBytes, ok, low, message)
}

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "0 B"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) "${value.toLong()} ${units[unit]}" else "%.1f %s".format(value, units[unit])
}
