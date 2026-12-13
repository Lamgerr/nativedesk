package com.termux.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.DesktopStarter
import com.termux.shared.shell.command.ExecutionCommand
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_SERVICE

/**
 * Starts the X server and the desktop session as named Termux sessions. Using
 * TermuxService is what makes them visible in the session list; using a plain
 * nohup shell would leave the list empty.
 */
class TermuxDesktopStarter(
    private val context: Context,
    private val paths: DesktopPaths,
) : DesktopStarter {
    override fun startXServer(): Boolean =
        start(paths.x11Launcher, X11_SESSION, "NativeDesk X server")

    override fun startDesktopSession(): Boolean =
        start(paths.sessionLauncher, DESKTOP_SESSION, "NativeDesk desktop session")

    private fun start(executable: java.io.File, sessionName: String, label: String): Boolean {
        if (!executable.isFile) {
            Log.w(TAG, "Missing launcher: ${executable.absolutePath}")
            return false
        }

        val intent = Intent(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE).apply {
            setClass(context, TermuxService::class.java)
            data = Uri.Builder()
                .scheme(TERMUX_SERVICE.URI_SCHEME_SERVICE_EXECUTE)
                .path(executable.absolutePath)
                .build()
            putExtra(TERMUX_SERVICE.EXTRA_RUNNER, ExecutionCommand.Runner.TERMINAL_SESSION.getName())
            putExtra(TERMUX_SERVICE.EXTRA_SHELL_NAME, sessionName)
            putExtra(
                TERMUX_SERVICE.EXTRA_SHELL_CREATE_MODE,
                ExecutionCommand.ShellCreateMode.NO_SHELL_WITH_NAME.getMode(),
            )
            putExtra(
                TERMUX_SERVICE.EXTRA_SESSION_ACTION,
                TERMUX_SERVICE.VALUE_EXTRA_SESSION_ACTION_KEEP_CURRENT_SESSION_AND_DONT_OPEN_ACTIVITY.toString(),
            )
            putExtra(TERMUX_SERVICE.EXTRA_COMMAND_LABEL, label)
            putExtra(TERMUX_SERVICE.EXTRA_WORKDIR, paths.home.absolutePath)
        }

        return try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (throwable: Throwable) {
            Log.e(TAG, "Could not start $label", throwable)
            false
        }
    }

    private companion object {
        const val TAG = "NativeDesk"
        const val X11_SESSION = "nativedesk-x11"
        const val DESKTOP_SESSION = "nativedesk-desktop"
    }
}
