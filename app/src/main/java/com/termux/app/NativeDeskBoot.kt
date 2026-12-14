package com.termux.app

import android.content.Context
import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.InstallGate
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
            InstallGate.isOpen(state, paths.installComplete) -> {
                if (!paths.finalizeDone.isFile) {
                    NativeDeskSetupService.start(context)
                } else if (paths.autostartEnabled.isFile) {
                    DesktopSessionService.fullCheck(context, allowStart = desktopAutostart(context))
                }
            }
            state.isComplete -> NativeDeskSetupService.start(context)
            request.exists() -> NativeDeskSetupService.start(context)
            else -> Unit
        }
    }

    private fun desktopAutostart(context: Context): Boolean =
        context.getSharedPreferences("nativedesk-preflight", Context.MODE_PRIVATE)
            .getBoolean("startOnApp", false)

    fun onPackageReplaced(context: Context) {
        val paths = DesktopPaths.fromFilesDir(context.filesDir)
        val state = StateStore(paths.stateFile).load()
        val request = SetupRequestStore(paths.setupRequestFile)
        when {
            InstallGate.isOpen(state, paths.installComplete) -> {
                if (!paths.finalizeDone.isFile) {
                    NativeDeskSetupService.start(context)
                } else if (paths.autostartEnabled.isFile) {
                    DesktopSessionService.fullCheck(context, allowStart = desktopAutostart(context))
                }
            }
            state.isComplete -> NativeDeskSetupService.start(context)
            request.exists() -> NativeDeskSetupService.start(context)
            else -> Unit
        }
    }
}
