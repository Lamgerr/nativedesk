package com.termux.app.desktop

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.FileOutputStream

/** Copies historical ANR traces into the user-visible desktop log. */
object AnrTraceWriter {
    fun writeAsync(context: Context, paths: DesktopPaths) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        Thread({
            runCatching { write(context, paths) }
        }, "nativedesk-anr-trace").apply { isDaemon = true }.start()
    }

    private fun write(context: Context, paths: DesktopPaths) {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return
        val reasons = manager.getHistoricalProcessExitReasons(context.packageName, 0, 20)
            .filter { it.reason == android.app.ApplicationExitInfo.REASON_ANR }
        if (reasons.isEmpty()) return
        val output = paths.anrLog
        output.parentFile?.mkdirs()
        output.writeText("")
        reasons.forEach { reason ->
            output.appendText(
                "===== ANR at ${reason.timestamp} (importance ${reason.importance}) =====\n",
            )
            reason.traceInputStream?.use { input ->
                FileOutputStream(output, true).use { stream -> input.copyTo(stream, 64 * 1024) }
            }
            output.appendText("\n")
        }
    }
}
