package com.termux.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.io.File;

public class NativeDeskBootReceiver extends BroadcastReceiver {
    private static final String TAG = "NativeDeskBoot";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;

        Context appContext = context.getApplicationContext();
        boolean provisioned = new File(new File(appContext.getFilesDir(), "home"), ".nativedesk-provisioned").isFile();
        boolean startOnBoot = appContext.getSharedPreferences("nativedesk-preflight", Context.MODE_PRIVATE)
            .getBoolean("startOnBoot", true);

        if (!startOnBoot || !provisioned) return;

        // BOOT_COMPLETED gives the receiver a short window. Start the X server
        // and desktop off the main thread, then ask the launcher to show the
        // boot screen and open the display. The receiver still owns the wake
        // lock while the async work runs.
        final BroadcastReceiver.PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                NativeDeskSetupKt.startDesktop(appContext);
                Intent launch = new Intent(appContext, NativeDeskSetupActivity.class)
                    .putExtra(NativeDeskSetupActivity.EXTRA_AUTOSTART, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                appContext.startActivity(launch);
            } catch (Throwable throwable) {
                // Background activity starts can be rejected on newer Android
                // versions. The Termux foreground notification still gives the
                // user a one-tap route into the desktop.
                Log.e(TAG, "Could not autostart the NativeDesk display", throwable);
            } finally {
                pending.finish();
            }
        }, "NativeDeskBoot").start();
    }
}
