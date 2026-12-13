package com.termux.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.termux.R
import com.termux.app.desktop.AutostartRunner
import com.termux.app.desktop.CheckId
import com.termux.app.desktop.DesktopHealthChecker
import com.termux.app.desktop.DesktopHealthState
import com.termux.app.desktop.DesktopLog
import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.DesktopRuntime
import com.termux.app.desktop.DesktopSupervisor
import com.termux.app.desktop.HealthStatus
import com.termux.app.desktop.HealthStore
import com.termux.app.desktop.InstallLock
import com.termux.app.desktop.InstallStatus
import com.termux.app.desktop.MissingStepRepair
import com.termux.app.desktop.ProcessCommandRunner
import com.termux.app.desktop.RepairGate
import com.termux.app.desktop.RepairLadder
import com.termux.app.desktop.SetupEngine
import com.termux.app.desktop.SetupRequestStore
import com.termux.app.desktop.SoftwareRenderingStore
import com.termux.app.desktop.StateStore
import com.termux.app.desktop.StorageRequirements
import com.termux.app.desktop.checkStorage
import com.termux.app.desktop.formatBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Owns the single X server and desktop session, and hosts DesktopSupervisor.
 * Activities only attach and detach a surface; they never start X or the
 * session themselves.
 */
class DesktopSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var paths: DesktopPaths
    private lateinit var stateStore: StateStore
    private lateinit var supervisor: DesktopSupervisor
    private var visible = false
    private var lastStatus: HealthStatus? = null
    private var lowStorageWarned = false

    private val periodicCheck = object : Runnable {
        override fun run() {
            val setup = stateStore.load()
            // The home screen is visible without a display surface. Only the
            // X11 activity can satisfy the surface check.
            val surfaceVisible = DesktopRuntime.surfaceMonitor.isAttached()
            if (setup.isComplete) {
                supervisor.ensureRunning(surfaceVisible)
                warnIfStorageLow()
            }
            handler.postDelayed(this, if (visible || surfaceVisible) VISIBLE_INTERVAL_MS else BACKGROUND_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        paths = DesktopPaths.fromFilesDir(filesDir)
        paths.ensureDirectories()
        NativeDeskProvisioner.ensureSupportScripts(this)
        stateStore = StateStore(paths.stateFile)
        val runner = ProcessCommandRunner()
        val software = SoftwareRenderingStore(paths.renderingMode)
        val healthStore = HealthStore(paths.healthFile)
        val checker = DesktopHealthChecker(
            paths = paths,
            runner = runner,
            stateStore = stateStore,
            surfaceMonitor = DesktopRuntime.surfaceMonitor,
            freeBytes = { paths.usableSpace() },
            softwareRendering = { software.isSoftware() },
        )
        val setupEngine = SetupEngine(
            paths = paths,
            runner = runner,
            stateStore = stateStore,
            lock = InstallLock(paths.installLockFile),
            requestStore = SetupRequestStore(paths.setupRequestFile),
            autostart = AutostartRunner(paths, runner),
        )
        val ladder = RepairLadder(
            paths = paths,
            runner = runner,
            softwareRendering = software,
            missingSteps = MissingStepRepair { setupEngine.resumeMissingSteps() },
            log = { DesktopLog.append(paths.healthLog, it) },
        )
        supervisor = DesktopSupervisor(
            paths = paths,
            stateStore = stateStore,
            checker = checker,
            ladder = ladder,
            healthStore = healthStore,
            installLock = InstallLock(paths.installLockFile),
            softwareRendering = software,
            gate = RepairGate(),
            log = { DesktopLog.append(paths.healthLog, it) },
        )
        startAsForeground()
        scope.launch {
            supervisor.state.collectLatest { state ->
                DesktopRuntime.publish(state)
                updateNotification(state)
            }
        }
        handler.post(periodicCheck)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENSURE -> {
                visible = intent.getBooleanExtra(EXTRA_VISIBLE, visible)
                handler.post { supervisor.ensureRunning(DesktopRuntime.surfaceMonitor.isAttached()) }
            }
            ACTION_FULL_CHECK -> handler.post { supervisor.ensureRunning(false) }
            ACTION_VISIBLE -> {
                visible = true
                handler.post { supervisor.ensureRunning(DesktopRuntime.surfaceMonitor.isAttached()) }
                reschedule()
            }
            ACTION_INVISIBLE -> {
                visible = false
                reschedule()
            }
            ACTION_SURFACE_ATTACHED -> {
                visible = true
                DesktopRuntime.attachSurface()
                handler.post { supervisor.ensureRunning(true) }
            }
            ACTION_SURFACE_DETACHED -> DesktopRuntime.detachSurface()
            ACTION_FRAME -> DesktopRuntime.onFrame()
            ACTION_FIX -> handler.post { supervisor.repair(userInitiated = true) }
            ACTION_STOP -> {
                handler.removeCallbacks(periodicCheck)
                stopForeground(true)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(periodicCheck)
        scope.cancel()
        stopForeground(true)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun reschedule() {
        handler.removeCallbacks(periodicCheck)
        handler.post(periodicCheck)
    }

    private fun startAsForeground() {
        createChannel()
        val notification = buildNotification(DesktopRuntime.health.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(state: DesktopHealthState) {
        if (state.status == lastStatus && state.status != HealthStatus.FAILED) return
        lastStatus = state.status
        // Keep the mandatory foreground notification current without raising
        // a new alert for successful self-repairs. Only FAILED is user-facing.
        if (state.status != HealthStatus.FAILED) {
            startForeground(NOTIFICATION_ID, buildNotification(state))
            return
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun buildNotification(state: DesktopHealthState): Notification {
        createChannel()
        val open = Intent(this, NativeDeskSetupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val content = PendingIntent.getActivity(
            this,
            0,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.application_name))
            .setContentText(state.message)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setColor(0xFF607D8B.toInt())
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(content)

        if (state.status == HealthStatus.FAILED) {
            val fix = Intent(this, DesktopSessionService::class.java).setAction(ACTION_FIX)
            builder.addAction(
                0,
                "Fix desktop",
                PendingIntent.getService(
                    this,
                    2,
                    fix,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        return builder.build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Desktop health", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun warnIfStorageLow() {
        val storage = checkStorage(
            paths.usableSpace(),
            StorageRequirements.LOW_SPACE_BYTES,
        )
        if (storage.low && !lowStorageWarned) {
            lowStorageWarned = true
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val open = Intent(this, NativeDeskSetupActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Storage is low")
                .setContentText(
                    "Only ${formatBytes(storage.freeBytes)} free. Free at least " +
                        "${formatBytes(StorageRequirements.LOW_SPACE_BYTES)} for the desktop.",
                )
                .setSmallIcon(R.drawable.ic_service_notification)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        1,
                        open,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                .build()
            manager.notify(STORAGE_NOTIFICATION_ID, notification)
        } else if (!storage.low) {
            lowStorageWarned = false
        }
    }

    companion object {
        private const val CHANNEL_ID = "nativedesk_desktop_health"
        private const val NOTIFICATION_ID = 4711
        private const val STORAGE_NOTIFICATION_ID = 4712
        private const val VISIBLE_INTERVAL_MS = 30_000L
        private const val BACKGROUND_INTERVAL_MS = 15 * 60_000L
        const val ACTION_ENSURE = "com.termux.app.desktop.ENSURE"
        const val ACTION_FULL_CHECK = "com.termux.app.desktop.FULL_CHECK"
        const val ACTION_VISIBLE = "com.termux.app.desktop.VISIBLE"
        const val ACTION_INVISIBLE = "com.termux.app.desktop.INVISIBLE"
        const val ACTION_SURFACE_ATTACHED = "com.termux.app.desktop.SURFACE_ATTACHED"
        const val ACTION_SURFACE_DETACHED = "com.termux.app.desktop.SURFACE_DETACHED"
        const val ACTION_FRAME = "com.termux.app.desktop.FRAME"
        const val ACTION_FIX = "com.termux.app.desktop.FIX"
        const val ACTION_STOP = "com.termux.app.desktop.STOP"
        private const val EXTRA_VISIBLE = "visible"

        fun ensureRunning(context: Context, visible: Boolean = false) {
            start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_ENSURE).putExtra(EXTRA_VISIBLE, visible))
        }

        fun fullCheck(context: Context) {
            start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_FULL_CHECK))
        }

        fun setVisible(context: Context, visible: Boolean) {
            start(context, Intent(context, DesktopSessionService::class.java).setAction(if (visible) ACTION_VISIBLE else ACTION_INVISIBLE))
        }

        fun repair(context: Context) {
            start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_FIX))
        }

        @JvmStatic
        fun surfaceAttached(context: Context) {
            start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_SURFACE_ATTACHED))
        }

        @JvmStatic
        fun surfaceDetached(context: Context) {
            start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_SURFACE_DETACHED))
        }

        fun frame(context: Context) {
            start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_FRAME))
        }

        private fun start(context: Context, intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (throwable: Throwable) {
                // Background-start limits must never crash the activity.
                android.util.Log.w("NativeDesk", "Could not start desktop service", throwable)
            }
        }
    }
}
