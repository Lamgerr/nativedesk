package com.termux.app.desktop

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File

data class Diagnostics(
    val appCpuMs: Long = 0,
    val desktopCpuMs: Long = 0,
    val batteryTemperatureC: Float = 0f,
    val thermalStatus: Int = 0,
    val frameRate: Int = 0,
    val timings: Map<String, Long> = emptyMap(),
    val phase: String = "stopped",
)

object DiagnosticsReader {
    fun read(context: Context, state: DesktopState, pid: Int? = null): Diagnostics {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.div(10f) ?: 0f
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
        } else 0
        return Diagnostics(
            appCpuMs = processCpuMs(android.os.Process.myPid()),
            desktopCpuMs = pid?.let(::processCpuMs) ?: 0L,
            batteryTemperatureC = temp,
            thermalStatus = thermal,
            frameRate = state.frameRate,
            timings = state.timings,
            phase = state.status.key,
        )
    }

    /** utime + stime from /proc/<pid>/stat, in clock ticks (10 ms on Android). */
    fun processCpuMs(pid: Int): Long {
        val line = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return 0
        val fields = line.substringAfterLast(") ").split(' ')
        val ticks = (fields.getOrNull(11)?.toLongOrNull() ?: 0) + (fields.getOrNull(12)?.toLongOrNull() ?: 0)
        return ticks * 10
    }
}
