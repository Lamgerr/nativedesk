package com.termux.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.io.File;

public class NativeDeskBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;

        Context appContext = context.getApplicationContext();
        boolean startOnBoot = appContext.getSharedPreferences("nativedesk-preflight", Context.MODE_PRIVATE)
            .getBoolean("startOnBoot", false);
        boolean provisioned = new File(new File(appContext.getFilesDir(), "home"), ".nativedesk-provisioned").isFile();

        if (startOnBoot && provisioned) {
            // Background start only: no terminal UI at device boot. The X11
            // display activity is opened when the user launches NativeDesk.
            NativeDeskSetupKt.startDesktop(appContext);
        }
    }
}
