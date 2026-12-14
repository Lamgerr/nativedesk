package com.termux.app;

import android.content.Context;
import android.os.StrictMode;

import com.termux.BuildConfig;
import com.termux.app.desktop.DesktopRuntime;
import com.termux.x11.SurfaceLifecycleBridge;
import com.termux.shared.errors.Error;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxBootstrap;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.crash.TermuxCrashUtils;
import com.termux.shared.termux.file.TermuxFileUtils;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;
import com.termux.shared.termux.shell.am.TermuxAmSocketServer;
import com.termux.shared.termux.shell.TermuxShellManager;
import com.termux.shared.termux.theme.TermuxThemeUtils;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Merged NativeDesk application class. Extending {@code LorieApp} (instead of
 * the other way round) keeps the module graph acyclic — {@code :app} depends
 * on {@code :lorie}, never the reverse — while X11 casts of the application
 * context to {@code LorieApp} keep working because this instance is a
 * subclass. {@code LorieApp.onCreate()} (X11 preferences and notification
 * channel) therefore runs first via {@code super.onCreate()}, then the
 * Termux bootstrap/shell initialization below.
 */
public class TermuxApplication extends com.termux.x11.LorieApp {

    private static final String LOG_TAG = "TermuxApplication";
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "nativedesk-io");
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static volatile TermuxAppSharedPreferences sSharedPreferences;

    public static TermuxAppSharedPreferences getSharedPreferences() {
        return sSharedPreferences;
    }

    public void onCreate() {
        super.onCreate();
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder()
                .detectAll().penaltyLog().build());
            StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder()
                .detectAll().penaltyLog().build());
        }

        Context context = getApplicationContext();
        // Repair a login shell link written by old Termux chsh versions before
        // TermuxActivity can start its terminal. The repair touches the file
        // system, so it must never run on the main thread.
        IO_EXECUTOR.execute(() -> {
            NativeDeskProvisioner.ensureLoginShell(context);
            NativeDeskProvisioner.ensureTheme(context);
        });

        // The single X11 activity only reports its surface lifecycle; the
        // DesktopSessionService owns the X server and session. Register through
        // the bridge so Application startup does not load MainActivity and its
        // native display library.
        SurfaceLifecycleBridge.setListener(new SurfaceLifecycleBridge.Listener() {
            @Override public void onSurfaceAttached() {
                DesktopRuntime.INSTANCE.attachSurface();
                DesktopSessionService.surfaceAttached(context);
            }
            @Override public void onSurfaceDetached() {
                DesktopRuntime.INSTANCE.detachSurface();
                DesktopSessionService.surfaceDetached(context);
            }
            @Override public void onFrame() { DesktopRuntime.INSTANCE.onFrame(); }
            @Override public void onFrameRate(int framesPerSecond) { DesktopRuntime.INSTANCE.publishFrameRate(framesPerSecond); }
        });

        // Set crash handler for the app
        TermuxCrashUtils.setDefaultCrashHandler(this);

        // Set log config for the app
        setLogConfig(context);

        Logger.logDebug("Starting Application");

        // Set TermuxBootstrap.TERMUX_APP_PACKAGE_MANAGER and TermuxBootstrap.TERMUX_APP_PACKAGE_VARIANT
        TermuxBootstrap.setTermuxPackageManagerAndVariant(BuildConfig.TERMUX_PACKAGE_VARIANT);

        // Init app wide SharedProperties loaded from termux.properties
        TermuxAppSharedProperties properties = TermuxAppSharedProperties.init(context);

        // Init app wide shell manager
        TermuxShellManager shellManager = TermuxShellManager.init(context);

        // Set NightMode.APP_NIGHT_MODE
        TermuxThemeUtils.setAppNightMode(properties.getNightMode());

        // Check and create termux files directory. If failed to access it like in case of secondary
        // user or external sd card installation, then don't run files directory related code
        Error error = TermuxFileUtils.isTermuxFilesDirectoryAccessible(this, true, true);
        boolean isTermuxFilesDirectoryAccessible = error == null;
        if (isTermuxFilesDirectoryAccessible) {
            Logger.logInfo(LOG_TAG, "Termux files directory is accessible");

            error = TermuxFileUtils.isAppsTermuxAppDirectoryAccessible(true, true);
            if (error != null) {
                Logger.logErrorExtended(LOG_TAG, "Create apps/termux-app directory failed\n" + error);
                return;
            }

            // Setup termux-am-socket server
            TermuxAmSocketServer.setupTermuxAmSocketServer(context);
        } else {
            Logger.logErrorExtended(LOG_TAG, "Termux files directory is not accessible\n" + error);
        }

        // Init TermuxShellEnvironment constants and caches after everything has been setup including termux-am-socket server
        TermuxShellEnvironment.init(this);

        if (isTermuxFilesDirectoryAccessible) {
            TermuxShellEnvironment.writeEnvironmentToFile(this);
        }
    }

    public static void setLogConfig(Context context) {
        Logger.setDefaultLogTag(TermuxConstants.TERMUX_APP_NAME);

        // Load the log level from shared preferences and set it to the {@link Logger.CURRENT_LOG_LEVEL}
        TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(context);
        if (preferences == null) return;
        sSharedPreferences = preferences;
        preferences.setLogLevel(null, preferences.getLogLevel());
    }

}
