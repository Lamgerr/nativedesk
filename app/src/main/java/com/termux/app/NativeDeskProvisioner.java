package com.termux.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_SERVICE;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** First-run provisioning for NativeDesk. Keeps Termux package id and $PREFIX unchanged. */
public final class NativeDeskProvisioner {
    private static final String ASSET_DIRECTORY = "nativedesk";
    private static final String SETUP_SCRIPT_NAME = "setup-nativedesk.sh";
    private static final String PROFILE_NAME = "nativedesk-minimal.conf";
    private static final String KITTY_PROFILE_NAME = "kitty.conf";
    private static final String MARKER_NAME = ".nativedesk-provisioned";

    private NativeDeskProvisioner() {}

    /** Runs once after Termux bootstrap is ready. Returns true when provisioning was submitted. */
    public static boolean maybeProvision(Context context) {
        if (context == null) return false;

        Context appContext = context.getApplicationContext();
        File homeDirectory = new File(appContext.getFilesDir(), "home");
        File marker = new File(homeDirectory, MARKER_NAME);
        if (marker.isFile()) return false;

        File prefixDirectory = new File(appContext.getFilesDir(), "usr");
        File bash = new File(prefixDirectory, "bin/bash");
        File pkg = new File(prefixDirectory, "bin/pkg");
        if (!bash.isFile() || !pkg.isFile()) return false;

        try {
            File nativeDeskDirectory = new File(homeDirectory, ".nativedesk");
            if (!nativeDeskDirectory.isDirectory() && !nativeDeskDirectory.mkdirs()) {
                throw new IOException("Cannot create " + nativeDeskDirectory);
            }

            File setupScript = new File(nativeDeskDirectory, SETUP_SCRIPT_NAME);
            File profile = new File(nativeDeskDirectory, PROFILE_NAME);
            File kittyProfile = new File(nativeDeskDirectory, KITTY_PROFILE_NAME);
            copyAsset(appContext, ASSET_DIRECTORY + "/" + SETUP_SCRIPT_NAME, setupScript);
            copyAsset(appContext, ASSET_DIRECTORY + "/" + PROFILE_NAME, profile);
            copyAsset(appContext, ASSET_DIRECTORY + "/" + KITTY_PROFILE_NAME, kittyProfile);
        } catch (IOException exception) {
            android.util.Log.e("NativeDesk", "Failed to copy provisioning assets", exception);
            return false;
        }

        return runTermuxCommand(
            appContext,
            "bash \"$HOME/.nativedesk/" + SETUP_SCRIPT_NAME + "\"",
            homeDirectory.getAbsolutePath(),
            "NativeDesk setup"
        );
    }

    /** Sends a command to the normal Termux shell. No proot or separate Linux runtime is used. */
    public static boolean runTermuxCommand(Context context, String command, String workingDirectory, String sessionName) {
        if (context == null || command == null || command.isEmpty()) return false;

        Context appContext = context.getApplicationContext();
        File bash = new File(appContext.getFilesDir(), "usr/bin/bash");
        if (!bash.isFile()) return false;

        Intent intent = new Intent(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE);
        intent.setComponent(new ComponentName(appContext, TermuxService.class));
        intent.setData(Uri.fromFile(bash));
        intent.putExtra(TERMUX_SERVICE.EXTRA_ARGUMENTS, new String[]{"-lc", command});
        intent.putExtra(TERMUX_SERVICE.EXTRA_WORKDIR, workingDirectory == null ? appContext.getFilesDir().getAbsolutePath() : workingDirectory);
        intent.putExtra(TERMUX_SERVICE.EXTRA_BACKGROUND, false);
        intent.putExtra(TERMUX_SERVICE.EXTRA_SHELL_NAME, sessionName == null ? "NativeDesk" : sessionName);
        intent.putExtra(TERMUX_SERVICE.EXTRA_COMMAND_LABEL, sessionName == null ? "NativeDesk" : sessionName);
        intent.putExtra(TERMUX_SERVICE.EXTRA_COMMAND_DESCRIPTION, "NativeDesk native Termux provisioning");

        try {
            appContext.startService(intent);
            return true;
        } catch (RuntimeException exception) {
            android.util.Log.e("NativeDesk", "Failed to start provisioning session", exception);
            return false;
        }
    }

    private static void copyAsset(Context context, String assetName, File destination) throws IOException {
        try (InputStream input = context.getAssets().open(assetName);
             OutputStream output = new FileOutputStream(destination, false)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
        }
    }
}
