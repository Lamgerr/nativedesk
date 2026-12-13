package com.termux.app

import android.content.Context
import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.SetupRequestStore
import com.termux.app.desktop.StateStore

/**
 * Boot and app-update routing. It only starts services; it never opens an
 * activity. Android 15 permits specialUse foreground services from
 * BOOT_COMPLETED, while dataSync/media/camera/microphone types are restricted.
 */
object NativeDeskBoot {
    fun onBoot(context: Context) {
        val paths = DesktopPaths.fromFilesDir(context.filesDir)
        val state = StateStore(paths.stateFile).load()
        val request = SetupRequestStore(paths.setupRequestFile)
        when {
            state.isComplete -> {
                if (paths.autostartEnabled.isFile) DesktopSessionService.fullCheck(context, allowStart = true)
            }
            request.exists() -> NativeDeskSetupService.start(context)
            else -> Unit
        }
    }

    fun onPackageReplaced(context: Context) {
        val paths = DesktopPaths.fromFilesDir(context.filesDir)
        val state = StateStore(paths.stateFile).load()
        val request = SetupRequestStore(paths.setupRequestFile)
        when {
            state.isComplete -> {
                if (paths.autostartEnabled.isFile) DesktopSessionService.fullCheck(context, allowStart = true)
            }
            request.exists() -> NativeDeskSetupService.start(context)
            else -> Unit
        }
    }
}
