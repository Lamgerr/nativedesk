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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.termux.R
import com.termux.app.desktop.DesktopLog
import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.DesktopPhase
import com.termux.app.desktop.DesktopRuntime
import com.termux.app.desktop.DesktopSession
import com.termux.app.desktop.DesktopState
import com.termux.app.desktop.DesktopStateMachine
import com.termux.app.desktop.DesktopSupervisor
import com.termux.app.desktop.HealthReport
import com.termux.app.desktop.HealthStatus
import com.termux.app.desktop.InstallGate
import com.termux.app.desktop.DiagnosticsReader
import com.termux.app.desktop.ProcessCommandRunner
import com.termux.app.desktop.StateStore
import com.termux.app.desktop.TermuxX11Loader
import com.termux.app.desktop.StorageRequirements
import com.termux.app.desktop.checkStorage
import com.termux.app.desktop.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

/** The one owner of the desktop process group. */
class DesktopSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var paths: DesktopPaths
    private lateinit var session: DesktopSession
    private lateinit var machine: DesktopStateMachine
    private lateinit var supervisor: DesktopSupervisor
    private lateinit var stateStore: StateStore
    private lateinit var provisioning: Job
    @Volatile private var visible = false
    @Volatile private var displayVisible = false
    @Volatile private var lowStorageWarned = false
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private val autoStop = Runnable {
        if (!visible && !keepRunning()) scope.launch { session.stop("idle timeout") }
    }
    private val healthCheck = Runnable { runHealthCheck() }

    override fun onCreate() {
        super.onCreate()
        paths = DesktopPaths.fromFilesDir(filesDir)
        machine = DesktopStateMachine()
        stateStore = StateStore(paths.stateFile)
        val runner = ProcessCommandRunner()
        session = DesktopSession(
            paths = paths,
            runner = runner,
            machine = machine,
            ensureLoader = {
                TermuxX11Loader.ensureInstalled(
                    this@DesktopSessionService,
                    paths,
                    runner,
                    com.termux.x11.BuildConfig.COMMIT,
                    log = { DesktopLog.append(paths.desktopLogFile, it) },
                )
            },
            log = { DesktopLog.append(paths.desktopLogFile, it) },
        )
        supervisor = DesktopSupervisor(
            paths = paths,
            runner = runner,
            session = session,
            stateStore = StateStore(paths.stateFile),
            log = { DesktopLog.append(paths.desktopLogFile, it) },
        )
        provisioning = scope.launch {
            paths.ensureDirectories()
            NativeDeskProvisioner.ensureSupportScripts(this@DesktopSessionService)
            NativeDeskProvisioner.ensureTheme(this@DesktopSessionService)
        }
        startAsForeground()
        scope.launch {
            machine.state.collectLatest { state ->
                DesktopRuntime.publish(state)
                updateNotification(state)
            }
        }
        registerThermalListener()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            null -> if (paths.desktopRequested.isFile) ensure(allowStart = true)
            ACTION_ENSURE -> {
                visible = intent.getBooleanExtra(EXTRA_VISIBLE, visible)
                ensure(intent.getBooleanExtra(EXTRA_ALLOW_START, true))
            }
            ACTION_FULL_CHECK -> ensure(intent.getBooleanExtra(EXTRA_ALLOW_START, paths.autostartEnabled.isFile))
            ACTION_VISIBLE -> {
                // Visibility alone must not start the desktop. The user opens
                // it explicitly, or the autostart setting does so after setup.
                visible = true
                handler.removeCallbacks(autoStop)
                scheduleHealth(30_000L)
            }
            ACTION_INVISIBLE -> {
                visible = false
                scheduleAutoStop()
                scheduleHealth(15 * 60_000L)
            }
            ACTION_SURFACE_ATTACHED -> {
                visible = true
                displayVisible = true
                DesktopRuntime.attachSurface()
                ensure(true)
            }
            ACTION_SURFACE_DETACHED -> {
                displayVisible = false
                DesktopRuntime.detachSurface()
            }
            ACTION_FRAME -> {
                DesktopRuntime.onFrame()
                if (session.shouldPostFrame()) scope.launch { session.onFrame() }
            }
            ACTION_FIX -> repairNow()
            ACTION_DIAGNOSTICS -> publishDiagnostics()
            ACTION_STOP -> scope.launch {
                paths.desktopRequested.delete()
                handler.removeCallbacks(healthCheck)
                displayVisible = false
                session.stop("user stop")
                stopForeground(true)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun ensure(allowStart: Boolean) {
        scope.launch {
            try {
                provisioning.join()
                val canStart = allowStart && gateOpen()
                if (allowStart && !canStart) {
                    val state = machine.transition(DesktopPhase.STOPPED, "Setup in progress. The desktop opens when setup finishes.")
                    publishDiagnostics(state)
                    return@launch
                }
                if (canStart) paths.desktopRequested.writeText("1\n")
                var state = session.ensureRunning(canStart)
                if (canStart && state.status == DesktopPhase.RUNNING) {
                    // DEGRADED means optional components are still coming up.
                    // DOWN waits for the user. Only FAILED triggers a repair.
                    var report = supervisor.check(requireSurface = false)
                    if (DesktopSupervisor.shouldAutoRepair(report.status)) {
                        report = supervisor.repair(report)
                        if (report.status == HealthStatus.HEALTHY || report.status == HealthStatus.DEGRADED)
                            state = session.ensureRunning(allowStart = true)
                    }
                    publishHealth(report)
                } else if (canStart && state.status == DesktopPhase.FAILED) {
                    // The session or display process is actually gone. One
                    // repair attempt is allowed, under the supervisor lock.
                    val report = supervisor.repair()
                    publishHealth(report)
                    if (report.status == HealthStatus.HEALTHY || report.status == HealthStatus.DEGRADED)
                        state = session.ensureRunning(allowStart = true)
                }
                warnIfStorageLow()
                publishDiagnostics(state)
                scheduleHealth(if (visible) 30_000L else 15 * 60_000L)
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                failSafely("The desktop service could not finish opening the desktop.", throwable)
            }
        }
    }

    private fun repairNow() {
        scope.launch {
            try {
                provisioning.join()
                if (!gateOpen()) {
                    machine.transition(DesktopPhase.STOPPED, "Setup in progress. Repair is available when setup finishes.")
                    publishDiagnostics()
                    return@launch
                }
                val report = supervisor.repair()
                publishHealth(report)
                if (report.status == HealthStatus.HEALTHY || report.status == HealthStatus.DEGRADED)
                    session.ensureRunning(allowStart = true)
                publishDiagnostics()
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                failSafely("The desktop could not be repaired.", throwable)
            }
        }
    }

    private fun runHealthCheck() {
        scope.launch {
            try {
                if (!gateOpen()) {
                    machine.transition(DesktopPhase.STOPPED, "Setup in progress. The desktop opens when setup finishes.")
                    scheduleHealth(if (visible) 30_000L else 15 * 60_000L)
                    return@launch
                }
                if (!paths.desktopRequested.isFile && session.check() != null) {
                    scheduleHealth(if (visible) 30_000L else 15 * 60_000L)
                    return@launch
                }
                val report = supervisor.check(requireSurface = displayVisible)
                publishHealth(report)
                if (report.status == HealthStatus.FAILED) updateNotification(machine.current())
                scheduleHealth(if (visible) 30_000L else 15 * 60_000L)
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                failSafely("The desktop health check failed.", throwable)
            }
        }
    }

    private suspend fun failSafely(message: String, throwable: Throwable) {
        DesktopLog.append(paths.desktopLogFile, "$message ${throwable.message.orEmpty()}")
        runCatching {
            machine.transition(DesktopPhase.FAILED, message, "service", emptyMap(), machine.current().softwareRendering, machine.current().thermalStatus)
        }
        scheduleHealth(if (visible) 30_000L else 15 * 60_000L)
    }

    private fun gateOpen(): Boolean = InstallGate.isOpen(stateStore.load(), paths.installComplete)

    private fun scheduleHealth(delayMs: Long) {
        handler.removeCallbacks(healthCheck)
        handler.postDelayed(healthCheck, delayMs)
    }

    private fun publishHealth(report: HealthReport) {
        val phase = when (report.status) {
            HealthStatus.HEALTHY -> DesktopPhase.RUNNING
            HealthStatus.DEGRADED -> DesktopPhase.DEGRADED
            HealthStatus.REPAIRING -> DesktopPhase.STARTING
            HealthStatus.DOWN, HealthStatus.FAILED -> DesktopPhase.FAILED
        }
        scope.launch {
            machine.transition(
                phase,
                report.message,
                report.failingCheck,
                machine.current().timings,
                machine.current().softwareRendering,
                machine.current().thermalStatus,
            )
        }
    }

    private fun publishDiagnostics(state: DesktopState = machine.current()) {
        val pid = runCatching { paths.sessionPidFile.readText().trim().toInt() }.getOrNull()
        DesktopRuntime.publishDiagnostics(DiagnosticsReader.read(this, state, pid))
    }

    private fun scheduleAutoStop() {
        handler.removeCallbacks(autoStop)
        if (keepRunning()) return
        handler.postDelayed(autoStop, BACKGROUND_STOP_MS)
    }

    private fun keepRunning(): Boolean =
        getSharedPreferences("nativedesk-preflight", Context.MODE_PRIVATE)
            .getBoolean("keepDesktopRunning", false)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Do not kill the desktop the instant the UI is hidden. The idle
        // timeout is the only background stop path.
        if (level >= TRIM_MEMORY_UI_HIDDEN && !visible) scheduleAutoStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoStop)
        handler.removeCallbacks(healthCheck)
        thermalListener?.let { listener ->
            if (Build.VERSION.SDK_INT >= 29) {
                (getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .removeThermalStatusListener(listener)
            }
        }
        scope.cancel()
        stopForeground(true)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerThermalListener() {
        if (Build.VERSION.SDK_INT < 29) return
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            scope.launch {
                val state = session.onThermalStatus(status)
                publishDiagnostics(state)
                if (status >= PowerManager.THERMAL_STATUS_SEVERE) notifyThermalOnce()
            }
        }
        thermalListener = listener
        power.addThermalStatusListener(listener)
    }

    private var thermalNotified = false
    private fun notifyThermalOnce() {
        if (thermalNotified) return
        thermalNotified = true
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(
            THERMAL_NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Desktop paused")
                .setContentText("The phone is hot. Rendering is paused until it cools down.")
                .setSmallIcon(R.drawable.ic_service_notification)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build(),
        )
    }

    private fun startAsForeground() {
        createChannel()
        val notification = buildNotification(machine.current())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(state: DesktopState) {
        if (state.status == DesktopPhase.FAILED) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(state))
        } else {
            startForeground(NOTIFICATION_ID, buildNotification(state))
        }
    }

    private fun buildNotification(state: DesktopState): Notification {
        createChannel()
        val open = Intent(this, NativeDeskSetupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.application_name))
            .setContentText(state.message)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setColor(0xFF607D8B.toInt())
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(content)
        if (state.status == DesktopPhase.FAILED) {
            val fix = Intent(this, DesktopSessionService::class.java).setAction(ACTION_FIX)
            builder.addAction(
                0,
                "Fix desktop",
                PendingIntent.getService(this, 2, fix, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
        }
        return builder.build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Desktop", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun warnIfStorageLow() {
        val storage = checkStorage(paths.usableSpace(), StorageRequirements.LOW_SPACE_BYTES)
        if (!storage.low || lowStorageWarned) {
            if (!storage.low) lowStorageWarned = false
            return
        }
        lowStorageWarned = true
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val open = Intent(this, NativeDeskSetupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        manager.notify(
            STORAGE_NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Storage is low")
                .setContentText("Only ${formatBytes(storage.freeBytes)} free. Free at least ${formatBytes(StorageRequirements.LOW_SPACE_BYTES)}.")
                .setSmallIcon(R.drawable.ic_service_notification)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .build(),
        )
    }

    companion object {
        private const val CHANNEL_ID = "nativedesk_desktop"
        private const val NOTIFICATION_ID = 4711
        private const val STORAGE_NOTIFICATION_ID = 4712
        private const val THERMAL_NOTIFICATION_ID = 4713
        private const val BACKGROUND_STOP_MS = 10 * 60_000L
        const val ACTION_ENSURE = "com.termux.app.desktop.ENSURE"
        const val ACTION_FULL_CHECK = "com.termux.app.desktop.FULL_CHECK"
        const val ACTION_VISIBLE = "com.termux.app.desktop.VISIBLE"
        const val ACTION_INVISIBLE = "com.termux.app.desktop.INVISIBLE"
        const val ACTION_SURFACE_ATTACHED = "com.termux.app.desktop.SURFACE_ATTACHED"
        const val ACTION_SURFACE_DETACHED = "com.termux.app.desktop.SURFACE_DETACHED"
        const val ACTION_FRAME = "com.termux.app.desktop.FRAME"
        const val ACTION_FIX = "com.termux.app.desktop.FIX"
        const val ACTION_DIAGNOSTICS = "com.termux.app.desktop.DIAGNOSTICS"
        const val ACTION_STOP = "com.termux.app.desktop.STOP"
        private const val EXTRA_VISIBLE = "visible"
        private const val EXTRA_ALLOW_START = "allow_start"

        fun ensureRunning(context: Context, visible: Boolean = false, allowStart: Boolean = true) = start(
            context,
            Intent(context, DesktopSessionService::class.java)
                .setAction(ACTION_ENSURE)
                .putExtra(EXTRA_VISIBLE, visible)
                .putExtra(EXTRA_ALLOW_START, allowStart),
        )

        fun fullCheck(context: Context, allowStart: Boolean = false) = start(
            context,
            Intent(context, DesktopSessionService::class.java)
                .setAction(ACTION_FULL_CHECK)
                .putExtra(EXTRA_ALLOW_START, allowStart),
        )

        fun setVisible(context: Context, visible: Boolean) = start(
            context,
            Intent(context, DesktopSessionService::class.java).setAction(if (visible) ACTION_VISIBLE else ACTION_INVISIBLE),
        )

        fun repair(context: Context) = start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_FIX))

        @JvmStatic
        fun surfaceAttached(context: Context) = start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_SURFACE_ATTACHED))

        @JvmStatic
        fun surfaceDetached(context: Context) = start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_SURFACE_DETACHED))

        fun frame(context: Context) = start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_FRAME))

        fun diagnostics(context: Context) = start(context, Intent(context, DesktopSessionService::class.java).setAction(ACTION_DIAGNOSTICS))

        private fun start(context: Context, intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ContextCompat.startForegroundService(context, intent)
                else context.startService(intent)
            } catch (throwable: Throwable) {
                android.util.Log.w("NativeDesk", "Could not start desktop service", throwable)
            }
        }
    }
}
