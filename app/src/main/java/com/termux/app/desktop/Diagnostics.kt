package com.termux.app.desktop

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.termux.x11.LatencyTracker
import java.io.File

data class Diagnostics(
    val appCpuMs: Long = 0,
    val desktopCpuMs: Long = 0,
    val batteryTemperatureC: Float = 0f,
    val thermalStatus: Int = 0,
    val frameRate: Int = 0,
    val timings: Map<String, Long> = emptyMap(),
    val phase: String = "stopped",
    val inputToFrameP50Ms: Double = 0.0,
    val inputToFrameP95Ms: Double = 0.0,
    val inputToCursorP50Ms: Double = 0.0,
    val inputToCursorP95Ms: Double = 0.0,
    val latencySamples: Int = 0,
    val cursorPath: String = "unknown",
    val failingCheck: String? = null,
    val repairRung: Int = 0,
    val safeMode: Boolean = false,
    val sessionLogTail: String = "",
)

object DiagnosticsReader {
    fun read(
        context: Context,
        state: DesktopState,
        pid: Int? = null,
        repairRung: Int = 0,
        safeMode: Boolean = false,
        sessionLogTail: String = "",
    ): Diagnostics {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.div(10f) ?: 0f
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
        } else 0
        val latency = LatencyTracker.snapshot()
        return Diagnostics(
            appCpuMs = processCpuMs(android.os.Process.myPid()),
            desktopCpuMs = pid?.let(::processCpuMs) ?: 0L,
            batteryTemperatureC = temp,
            thermalStatus = thermal,
            frameRate = state.frameRate,
            timings = state.timings,
            phase = state.status.key,
            inputToFrameP50Ms = latency.inputToFrameP50Ms,
            inputToFrameP95Ms = latency.inputToFrameP95Ms,
            inputToCursorP50Ms = latency.inputToCursorP50Ms,
            inputToCursorP95Ms = latency.inputToCursorP95Ms,
            latencySamples = latency.frameSamples,
            cursorPath = latency.cursorPath(),
            failingCheck = state.failingCheck,
            repairRung = repairRung,
            safeMode = safeMode,
            sessionLogTail = sessionLogTail,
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
