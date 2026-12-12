package com.termux.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import org.json.JSONObject;

/**
 * Transparent prompt used by {@link NativeDeskDeviceBridge} (and therefore
 * by the desktop settings app) to request runtime permissions such as
 * CAMERA or RECORD_AUDIO. Writes the result to
 * {@code $HOME/.nativedesk/bridge/permissions.json} and finishes.
 */
public class NativeDeskPermissionActivity extends Activity {
    private static final int REQUEST_CODE = 42;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String[] permissions = getIntent().getStringArrayExtra("permissions");
        if (permissions == null || permissions.length == 0) {
            finish();
            return;
        }
        requestPermissions(permissions, REQUEST_CODE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        try {
            JSONObject result = new JSONObject();
            JSONObject granted = new JSONObject();
            for (int i = 0; i < permissions.length; i++)
                granted.put(permissions[i], grantResults[i] == PackageManager.PERMISSION_GRANTED);
            result.put("granted", granted);
            result.put("ts", System.currentTimeMillis());
            File dir = new File(new File(getFilesDir(), "home"), ".nativedesk/bridge");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File tmp = new File(dir, "permissions.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(result.toString().getBytes(StandardCharsets.UTF_8));
            }
            File destination = new File(dir, "permissions.json");
            if (!tmp.renameTo(destination)) {
                try (FileOutputStream out = new FileOutputStream(destination)) {
                    out.write(result.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) {
        }
        finish();
    }
}
