package com.termux.x11;

import static android.os.Build.VERSION.SDK_INT;
import static com.termux.x11.CmdEntryPoint.ACTION_START;
import static com.termux.x11.LoriePreferences.ACTION_PREFERENCES_CHANGED;

import android.annotation.SuppressLint;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Build.VERSION_CODES;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;

import com.termux.x11.input.TouchInputHandler;

import java.lang.ref.WeakReference;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

public class LorieApp extends Application {
    // NativeDesk has a single unified notification (Termux sessions/tasks and
    // wake lock from TermuxService, X11 actions from TouchInputHandler),
    // posted solely by TermuxService as a foreground service. The id and
    // channel below must stay in sync with TermuxConstants
    // (TERMUX_APP_NOTIFICATION_ID / TERMUX_APP_NOTIFICATION_CHANNEL_ID);
    // they are spelled out here because :lorie must not depend on :app.
    public static final int NOTIFICATION_ID = 1337;
    static final String NOTIFICATION_CHANNEL_ID = "termux_notification_channel";
    static final String ACTION_REFRESH_NOTIFICATION = "com.termux.service_refresh_notification";

    public final Prefs builtInPrefs = new Prefs();
    public final Prefs secondaryPrefs = new Prefs();
    public NotificationManager notificationManager;
    public final Map<String, IBinder> pendingConnections = new HashMap<>();

    private final SharedPreferences.OnSharedPreferenceChangeListener preferencesChangedListener = (__, key) -> {
        for (MainActivity activity : MainActivity.getInstances())
            activity.onPreferencesChanged(key);
    };

    @Override
    @SuppressLint("ObsoleteSdkInt")
    public void onCreate() {
        super.onCreate();

        // A platform-supplied Context can identify as the host app's package in sharedUid builds.
        Context prefsCtx = this;
        if (!BuildConfig.APPLICATION_ID.equals(getPackageName())) {
            try {
                prefsCtx = createPackageContext(BuildConfig.APPLICATION_ID, 0);
            } catch (PackageManager.NameNotFoundException e) {
                throw new RuntimeException(e);
            }
        }

        builtInPrefs.attach(prefsCtx, PreferenceManager.getDefaultSharedPreferences(prefsCtx));
        secondaryPrefs.attach(prefsCtx, prefsCtx.getSharedPreferences("secondary", Context.MODE_PRIVATE));

        notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);

        builtInPrefs.get().registerOnSharedPreferenceChangeListener(preferencesChangedListener);
        secondaryPrefs.get().registerOnSharedPreferenceChangeListener(preferencesChangedListener);

        // Ensure the single unified notification channel exists. TermuxService
        // creates the same channel (same id, name and importance) when it
        // starts in the foreground, so whoever runs first wins consistently.
        if (SDK_INT >= VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID, "Termux App", NotificationManager.IMPORTANCE_LOW);
            channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            if (SDK_INT >= VERSION_CODES.Q)
                channel.setAllowBubbles(false);
            notificationManager.createNotificationChannel(channel);
        }
    }

    /** Picks builtInPrefs or secondaryPrefs depending on which display ctx's window is on. */
    public Prefs getPrefs(Context ctx) {
        boolean isSecondaryDisplay = ((WindowManager) ctx.getSystemService(WINDOW_SERVICE))
                .getDefaultDisplay().getDisplayId() != Display.DEFAULT_DISPLAY;
        return (isSecondaryDisplay && builtInPrefs.storeSecondaryDisplayPreferencesSeparately.get())
                ? secondaryPrefs : builtInPrefs;
    }

    // The unified notification is owned and posted by TermuxService (the
    // foreground service). X11 lifecycle/preference events only ask it to
    // rebuild, so there is exactly one notification: Termux session/task and
    // wake-lock state plus, while a display is present, the X11 actions from
    // TouchInputHandler.setupNotification().
    public void onActivityResumed(MainActivity activity) {
        requestUnifiedNotificationRefresh();
    }

    public void onActivityPaused() {
        requestUnifiedNotificationRefresh();
    }

    void refreshNotificationIfShown() {
        requestUnifiedNotificationRefresh();
    }

    void requestUnifiedNotificationRefresh() {
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(getPackageName(), "com.termux.app.TermuxService"));
            intent.setAction(ACTION_REFRESH_NOTIFICATION);
            startService(intent);
        } catch (Exception e) {
            Log.w("LorieApp", "Could not request unified notification refresh", e);
        }
    }

    public void onBroadcastReceive(Intent intent) {
        String action = intent.getAction();
        String extraTag = ACTION_START.equals(action) || MainActivity.ACTION_STOP.equals(action) || MainActivity.ACTION_CUSTOM.equals(action)
                ? intent.getStringExtra(CmdEntryPoint.EXTRA_DOCUMENT_TAG) : null;
        String tag = extraTag == null ? "" : extraTag;
        MainActivity activity = MainActivity.getInstance(tag);
        if (activity != null)
            activity.prefs = getPrefs(activity);

        switch (action == null ? "" : action) {
            case ACTION_START: {
                String serverCommit = intent.getStringExtra(CmdEntryPoint.EXTRA_SERVER_COMMIT);
                if (serverCommit != null && !BuildConfig.COMMIT.equals(serverCommit)) {
                    if (activity != null)
                        activity.showDisplayComponentMismatch(BuildConfig.COMMIT, serverCommit);
                    break;
                }
                Bundle bundle = intent.getBundleExtra(null);
                IBinder binder = bundle == null ? null : bundle.getBinder(null);
                if (binder == null || answerProbe(ICmdEntryInterface.Stub.asInterface(binder)))
                    break;

                IBinder activeService = activity != null && activity.service != null ? activity.service.asBinder() : null;
                IBinder pendingConnection = pendingConnections.get(tag);
                boolean sameConnection = binder.equals(activeService) || binder.equals(pendingConnection);
                if (!sameConnection && ((activeService != null && activeService.isBinderAlive()) || (pendingConnection != null && pendingConnection.isBinderAlive()))) {
                    try {
                        ICmdEntryInterface.Stub.asInterface(binder).reportFatalError("Termux:X11 already has an active X server connection.");
                    } catch (RemoteException ignored) {}
                    break;
                }

                try {
                    if (!sameConnection) {
                        WeakReference<IBinder> binderRef = new WeakReference<>(binder);
                        binder.linkToDeath(() -> {
                            IBinder deadBinder = binderRef.get();
                            if (deadBinder != null)
                                onConnectionDied(tag, deadBinder);
                        }, 0);
                    }
                } catch (RemoteException ignored) {}

                if (activity != null) {
                    try {
                        Log.v("LorieApp", "Got new ACTION_START intent");
                        activity.connectToService(binder);
                    } catch (Exception e) {
                        Log.e("LorieApp", "Something went wrong while we extracted connection details from binder.", e);
                    }
                } else {
                    pendingConnections.put(tag, binder);
                }
                break;
            }
            case MainActivity.ACTION_STOP:
                if (activity != null)
                    activity.finishAffinity();
                break;
            case ACTION_PREFERENCES_CHANGED:
                for (MainActivity a : MainActivity.getInstances()) {
                    a.prefs = getPrefs(a);
                    a.onPreferencesChanged(intent.getStringExtra("key"));
                }
                break;
            case MainActivity.ACTION_CUSTOM:
                Log.d("ACTION_CUSTOM", "action " + intent.getStringExtra("what"));
                if (activity != null) {
                    String resolved = intent.getStringExtra(TouchInputHandler.EXTRA_RESOLVED_ACTION);
                    if (resolved == null || !activity.mInputHandler.executeResolvedAction(resolved))
                        activity.mInputHandler.extractUserActionFromPreferences(activity.prefs, intent.getStringExtra("what")).accept(0, true);
                }
                break;
        }

        if (activity == null && !ACTION_START.equals(action) && !ACTION_PREFERENCES_CHANGED.equals(action))
            Log.w("LorieApp", "Got " + action + " but no MainActivity instance in this process");
    }

    // Gives a probing client an ImageReader surface instead of the activity and reports the first pixel it draws.
    private static boolean answerProbe(ICmdEntryInterface client) {
        try {
            if (!client.isProbing())
                return false;
        } catch (RemoteException e) {
            return false;
        }
        ImageReader reader = ImageReader.newInstance(64, 64, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(r -> {
            try (Image image = r.acquireLatestImage()) {
                if (image != null)
                    client.probeDrawn(image.getPlanes()[0].getBuffer().order(ByteOrder.LITTLE_ENDIAN).getInt(0));
            } catch (RemoteException | IllegalStateException ignored) {}
            r.close();
        }, null);
        new Handler(Looper.getMainLooper()).postDelayed(reader::close, 10000);
        try {
            client.windowChanged(reader.getSurface());
        } catch (RemoteException e) {
            reader.close();
        }
        return true;
    }

    private void onConnectionDied(String tag, IBinder binder) {
        pendingConnections.remove(tag, binder);

        MainActivity activity = MainActivity.getInstance(tag);
        if (activity != null && activity.service != null && activity.service.asBinder() == binder)
            activity.disconnectService();
    }

    public static class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            ((LorieApp) context.getApplicationContext()).onBroadcastReceive(intent);
        }
    }
}
