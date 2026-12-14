package com.termux.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.termux.R
import com.termux.app.desktop.AutostartRunner
import com.termux.app.desktop.DesktopLog
import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.InstallLock
import com.termux.app.desktop.InstallStatus
import com.termux.app.desktop.ProcessCommandRunner
import com.termux.app.desktop.SetupEngine
import com.termux.app.desktop.SetupRequestStore
import com.termux.app.desktop.SetupResult
import com.termux.app.desktop.SetupStep
import com.termux.app.desktop.StateStore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground owner of the first-run install. It survives the activity being
 * destroyed, the screen turning off and a process restart; SetupEngine reads
 * state.json and resumes at the first incomplete step.
 */
class NativeDeskSetupService : Service() {
    private val running = AtomicBoolean(false)
    private lateinit var paths: DesktopPaths
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        paths = DesktopPaths.fromFilesDir(filesDir)
        paths.ensureDirectories()
        startAsForeground()
        acquireWakeLock()
        // The configure step probes the secret vault through the file bridge.
        // Start it with setup instead of waiting for the user to open the desktop.
        NativeDeskDeviceBridge.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running.compareAndSet(false, true)) return START_STICKY
        Thread({
            try {
                runSetup()
            } finally {
                running.set(false)
                stopForeground(true)
                stopSelf()
            }
        }, "nativedesk-setup").start()
        return START_STICKY
    }

    private fun runSetup() {
        val stateStore = StateStore(paths.stateFile)
        val requestStore = SetupRequestStore(paths.setupRequestFile)
        val runner = ProcessCommandRunner()
        val engine = SetupEngine(
            paths = paths,
            runner = runner,
            stateStore = stateStore,
            lock = InstallLock(paths.installLockFile),
            requestStore = requestStore,
            autostart = AutostartRunner(paths, runner) { line ->
                SetupRuntime.line(line, ConsoleStyle.Dim)
            },
            freeBytes = { paths.usableSpace() },
            log = { line ->
                SetupRuntime.line(line, styleFor(line))
                if (line.startsWith("[ND_PROGRESS]") || line.startsWith("setup step")) {
                    updateNotification(line.take(160))
                }
            },
            onProgress = { step, fraction, message ->
                SetupRuntime.progress(step, fraction, message)
                updateNotification(message)
            },
        )

        SetupRuntime.reset()
        val result = engine.resume()
        when (result) {
            SetupResult.SUCCESS, SetupResult.ALREADY_COMPLETE -> {
                SetupRuntime.progress(SetupStep.FINALIZE, 1f, "Complete")
                SetupRuntime.line("Desktop ready", ConsoleStyle.Ok)
                SetupRuntime.status(InstallStatus.COMPLETE, "Setup complete")
                updateNotification("Setup complete")
                // Setup no longer opens an activity or the desktop. The user
                // opens the desktop from the home screen (or the setting).
                stopForeground(true)
                stopSelf()
            }
            SetupResult.BUSY -> {
                SetupRuntime.line("Setup is already running in another process.", ConsoleStyle.Error)
                SetupRuntime.status(InstallStatus.RUNNING, "Setup is already running")
            }
            SetupResult.NO_REQUEST -> {
                SetupRuntime.status(InstallStatus.FAILED, "Setup request is missing")
                SetupRuntime.line("Setup request is missing. Return to setup and try again.", ConsoleStyle.Error)
            }
            SetupResult.FAILED -> {
                val state = stateStore.load()
                SetupRuntime.status(InstallStatus.FAILED, state.message.ifBlank { "Installation failed" })
                SetupRuntime.line("Installation failed: ${state.message}", ConsoleStyle.Error)
                updateNotification("Installation failed")
            }
        }
    }

    private fun styleFor(line: String): ConsoleStyle = when {
        line.contains("ERROR", ignoreCase = true) || line.contains("failed", ignoreCase = true) -> ConsoleStyle.Error
        line.startsWith("[NativeDesk]") || line.contains("complete", ignoreCase = true) -> ConsoleStyle.Ok
        line.startsWith("[ND_PROGRESS]") -> ConsoleStyle.Primary
        else -> ConsoleStyle.Dim
    }

    private fun startAsForeground() {
        createChannel()
        val notification = buildNotification("Preparing installation")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val open = Intent(this, NativeDeskSetupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val content = PendingIntent.getActivity(
            this,
            10,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.application_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setColor(0xFF607D8B.toInt())
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(content)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Desktop setup", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock != null) return
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NativeDesk:setup").apply { acquire() }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "nativedesk_setup"
        private const val NOTIFICATION_ID = 4713

        fun start(context: Context) {
            val intent = Intent(context, NativeDeskSetupService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (throwable: Throwable) {
                android.util.Log.w("NativeDesk", "Could not start setup service", throwable)
            }
        }
    }
}
