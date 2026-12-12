package com.termux.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.Image;
import android.media.ImageReader;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSuggestion;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;
import android.util.Size;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * File-based bridge between the Linux desktop apps running in the X11
 * display (for example the NativeDesk Settings desktop app) and Android
 * device APIs that Linux processes cannot reach: audio routing (including
 * Bluetooth SCO/A2DP and BLE headsets), Wi-Fi scan/connect, camera still
 * capture, battery and runtime permissions.
 *
 * <p>Protocol (all inside {@code $HOME/.nativedesk/bridge/}, atomic
 * tmp-file-plus-rename writes on both sides):
 * <ul>
 *   <li>desktop writes {@code request.json} ({@code id}, {@code action}, args)</li>
 *   <li>this service writes {@code response.json} ({@code id}, {@code ok}, {@code message}, extras)</li>
 *   <li>this service periodically writes {@code status.json} with the full device state</li>
 * </ul>
 * Started from NativeDeskSetupActivity (desktop launch) and the X11
 * preferences activity; it only polls while the app process lives.
 */
public class NativeDeskDeviceBridge extends Service {
    private static final String LOG_TAG = "NativeDeskBridge";
    private static final long POLL_MS = 1000;

    public static void start(Context context) {
        try {
            context.startService(new Intent(context, NativeDeskDeviceBridge.class));
        } catch (RuntimeException e) {
            Log.w(LOG_TAG, "Could not start device bridge", e);
        }
    }

    private File bridgeDir;
    private HandlerThread thread;
    private Handler handler;
    private long lastRequestMtime = -1;
    private long lastStatusWrite = 0;
    private String lastStatusJson = "";
    private volatile JSONArray scanResults = new JSONArray();

    private final BroadcastReceiver scanReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateScanResults();
        }
    };

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            try {
                handleRequestIfNew();
                maybeWriteStatus();
            } catch (Exception e) {
                Log.e(LOG_TAG, "Bridge poll failed", e);
            }
            handler.postDelayed(this, POLL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        bridgeDir = new File(new File(getFilesDir(), "home"), ".nativedesk/bridge");
        //noinspection ResultOfMethodCallIgnored
        bridgeDir.mkdirs();
        thread = new HandlerThread("nativedesk-bridge");
        thread.start();
        handler = new Handler(thread.getLooper());

        IntentFilter filter = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            registerReceiver(scanReceiver, filter, RECEIVER_NOT_EXPORTED);
        else
            registerReceiver(scanReceiver, filter);

        handler.post(poll);
        NativeDeskPasskeyBridge.start(this);
        Log.i(LOG_TAG, "Device bridge started");
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(scanReceiver);
        } catch (RuntimeException ignored) {
        }
        NativeDeskPasskeyBridge.stop();
        if (handler != null)
            handler.removeCallbacks(poll);
        if (thread != null)
            thread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    // ------------------------------------------------------------------ files

    private File requestFile() {
        return new File(bridgeDir, "request.json");
    }

    private File responseFile() {
        return new File(bridgeDir, "response.json");
    }

    private File statusFile() {
        return new File(bridgeDir, "status.json");
    }

    private static String readFile(File file) throws IOException {
        java.io.InputStream in = new java.io.FileInputStream(file);
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1)
                out.write(buffer, 0, read);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    private static void writeAtomic(File destination, String contents) throws IOException {
        File tmp = new File(destination.getParentFile(), destination.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(contents.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(destination)) {
            //renameTo can fail across some filesystems for existing targets; fall back to copy.
            try (FileOutputStream out = new FileOutputStream(destination)) {
                out.write(contents.getBytes(StandardCharsets.UTF_8));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private void writeResponse(String id, boolean ok, String message, JSONObject extra) {
        try {
            JSONObject response = new JSONObject();
            response.put("id", id);
            response.put("ok", ok);
            response.put("message", message);
            response.put("ts", System.currentTimeMillis());
            if (extra != null) {
                JSONArray keys = extra.names();
                if (keys != null)
                    for (int i = 0; i < keys.length(); i++) {
                        String key = keys.optString(i);
                        response.put(key, extra.opt(key));
                    }
            }
            writeAtomic(responseFile(), response.toString());
        } catch (Exception e) {
            Log.e(LOG_TAG, "Failed to write response", e);
        }
    }

    // --------------------------------------------------------------- requests

    private void handleRequestIfNew() {
        File request = requestFile();
        if (!request.isFile())
            return;
        long mtime = request.lastModified();
        if (mtime == lastRequestMtime)
            return;
        lastRequestMtime = mtime;

        JSONObject json;
        try {
            json = new JSONObject(readFile(request));
        } catch (Exception e) {
            Log.w(LOG_TAG, "Bad request.json", e);
            return;
        }
        String id = json.optString("id");
        String action = json.optString("action");
        switch (action) {
            case "status":
                writeResponse(id, true, "ok", null);
                break;
            case "set_audio_output":
                setAudioDevice(id, json.optInt("deviceId", -1), false);
                break;
            case "set_audio_input":
                setAudioDevice(id, json.optInt("deviceId", -1), true);
                break;
            case "clear_audio_route":
                clearAudioRoute(id);
                break;
            case "mic_level":
                measureMicLevel(id);
                break;
            case "wifi_scan":
                wifiScan(id);
                break;
            case "wifi_connect":
                wifiConnect(id, json.optString("ssid"), json.optString("passphrase"), json.optString("security", "open"));
                break;
            case "wifi_disconnect":
                wifiDisconnect(id);
                break;
            case "wifi_set_enabled":
                wifiSetEnabled(id, json.optBoolean("enabled"));
                break;
            case "wifi_forget":
                wifiForget(id, json.optString("ssid"));
                break;
            case "wifi_open_settings":
                wifiOpenSettings(id);
                break;
            case "secret_set":
                secretSet(id, json);
                break;
            case "secret_get":
                secretGet(id, json.optString("service"), json.optString("account"));
                break;
            case "secret_list":
                secretList(id);
                break;
            case "secret_delete":
                secretDelete(id, json.optString("service"), json.optString("account"));
                break;
            case "camera_capture":
                cameraCapture(id, json.optString("cameraId"), json.optString("facing", "back"));
                break;
            case "request_permissions": {
                JSONArray perms = json.optJSONArray("permissions");
                List<String> list = new ArrayList<>();
                if (perms != null)
                    for (int i = 0; i < perms.length(); i++)
                        list.add(perms.optString(i));
                if (list.isEmpty()) {
                    writeResponse(id, false, "No permissions requested", null);
                } else {
                    Intent intent = new Intent(this, NativeDeskPermissionActivity.class);
                    intent.putExtra("permissions", list.toArray(new String[0]));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        startActivity(intent);
                        writeResponse(id, true, "Permission prompt opened on the device", null);
                    } catch (Exception e) {
                        writeResponse(id, false, "Could not open permission prompt: " + e.getMessage(), null);
                    }
                }
                break;
            }
            default:
                writeResponse(id, false, "Unknown action: " + action, null);
                break;
        }
    }

    private AudioManager audioManager() {
        return (AudioManager) getSystemService(AUDIO_SERVICE);
    }

    private static boolean isBluetoothType(int type) {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
            type == AudioDeviceInfo.TYPE_BLE_BROADCAST;
    }

    private static String audioTypeLabel(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_MIC: return "Built-in microphone";
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE: return "Earpiece";
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "Built-in speaker";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return "Wired headset (mic)";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: return "Wired headphones";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: return "Bluetooth (SCO)";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return "Bluetooth (A2DP)";
            case AudioDeviceInfo.TYPE_USB_DEVICE: return "USB audio";
            case AudioDeviceInfo.TYPE_USB_ACCESSORY: return "USB accessory";
            case AudioDeviceInfo.TYPE_USB_HEADSET: return "USB headset";
            case AudioDeviceInfo.TYPE_HDMI: return "HDMI";
            case AudioDeviceInfo.TYPE_TELEPHONY: return "Telephony";
            case AudioDeviceInfo.TYPE_FM: return "FM radio";
            case AudioDeviceInfo.TYPE_AUX_LINE: return "Aux line";
            case AudioDeviceInfo.TYPE_BLE_HEADSET: return "Bluetooth LE headset";
            case AudioDeviceInfo.TYPE_BLE_SPEAKER: return "Bluetooth LE speaker";
            default: return "Audio device " + type;
        }
    }

    private JSONObject audioDeviceToJson(AudioDeviceInfo info) {
        JSONObject device = new JSONObject();
        try {
            device.put("id", info.getId());
            device.put("type", info.getType());
            device.put("typeName", audioTypeLabel(info.getType()));
            String product = info.getProductName() != null ? info.getProductName().toString().trim() : "";
            device.put("label", product.isEmpty() ? audioTypeLabel(info.getType()) : product);
            device.put("bluetooth", isBluetoothType(info.getType()));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.getAddress() != null)
                device.put("address", info.getAddress());
        } catch (Exception ignored) {
        }
        return device;
    }

    @SuppressLint("WrongConstant")
    private void setAudioDevice(String requestId, int deviceId, boolean input) {
        AudioManager am = audioManager();
        List<AudioDeviceInfo> devices = new ArrayList<>();
        Collections.addAll(devices, am.getDevices(input ? AudioManager.GET_DEVICES_INPUTS : AudioManager.GET_DEVICES_OUTPUTS));
        AudioDeviceInfo target = null;
        for (AudioDeviceInfo info : devices)
            if (info.getId() == deviceId)
                target = info;
        if (target == null) {
            writeResponse(requestId, false, "Audio device " + deviceId + " is no longer available", null);
            return;
        }
        StringBuilder notes = new StringBuilder();
        boolean ok = false;
        // Bluetooth microphones are invisible to Termux/PulseAudio, so picking
        // one here is the only way to route it. Capture still needs the mic
        // permission, so ask for it right away when a Bluetooth input is chosen.
        if (input && isBluetoothType(target.getType()) &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            try {
                Intent intent = new Intent(this, NativeDeskPermissionActivity.class);
                intent.putExtra("permissions", new String[]{Manifest.permission.RECORD_AUDIO});
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                notes.append("microphone permission requested; ");
            } catch (Exception e) {
                notes.append("could not request microphone permission: ").append(e.getMessage()).append("; ");
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                ok = am.setCommunicationDevice(target);
                notes.append("setCommunicationDevice=").append(ok).append("; ");
            } catch (Exception e) {
                notes.append("setCommunicationDevice failed: ").append(e.getMessage()).append("; ");
            }
        }
        // Legacy routing, still needed for Bluetooth SCO on older Android and
        // as a fallback where setCommunicationDevice rejects media devices.
        try {
            if (target.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    target.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    //noinspection deprecation
                    am.startBluetoothSco();
                    notes.append("bluetooth SCO started; ");
                } else {
                    notes.append("Bluetooth communication device selected; ");
                }
                ok = true;
            } else if (target.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                //noinspection deprecation
                am.setBluetoothA2dpOn(true);
                notes.append("Bluetooth A2DP enabled; ");
                ok = true;
            }
        } catch (Exception e) {
            notes.append("legacy routing failed: ").append(e.getMessage()).append("; ");
        }
        writeResponse(requestId, ok,
            (ok ? "Using " : "Could not select ") + audioTypeLabel(target.getType()) +
                (input ? " as input. " : " as output. ") + notes, null);
    }

    /**
     * Records about a second from the currently routed microphone input
     * (which, after selecting a Bluetooth input above, is the Bluetooth SCO
     * microphone — the thing Termux/PulseAudio cannot show) and reports the
     * measured level so the desktop app can prove audio is actually flowing.
     */
    @SuppressLint("MissingPermission")
    private void measureMicLevel(String requestId) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            writeResponse(requestId, false, "Microphone permission is not granted. Use Grant microphone in NativeDesk Settings first.", null);
            return;
        }
        int sampleRate = 16000;
        int minBuffer = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferSize = Math.max(minBuffer, 8192);
        AudioRecord recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize);
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            recorder.release();
            writeResponse(requestId, false, "Could not open microphone input", null);
            return;
        }
        try {
            recorder.startRecording();
            short[] buffer = new short[1024];
            long deadline = System.currentTimeMillis() + 1200;
            long sumSquares = 0;
            long count = 0;
            int peak = 0;
            while (System.currentTimeMillis() < deadline) {
                int read = recorder.read(buffer, 0, buffer.length);
                if (read <= 0)
                    break;
                for (int i = 0; i < read; i++) {
                    int sample = Math.abs(buffer[i]);
                    if (sample > peak)
                        peak = sample;
                    sumSquares += (long) buffer[i] * buffer[i];
                    count++;
                }
            }
            recorder.stop();
            double rms = count > 0 ? Math.sqrt((double) sumSquares / count) : 0;
            double levelDb = rms > 0 ? Math.max(-90.0, 20 * Math.log10(rms / 32768.0)) : -90.0;
            double peakDb = peak > 0 ? Math.max(-90.0, 20 * Math.log10(peak / 32768.0)) : -90.0;
            JSONObject extra = new JSONObject();
            extra.put("levelDb", Math.round(levelDb * 10) / 10.0);
            extra.put("peakDb", Math.round(peakDb * 10) / 10.0);
            extra.put("samples", count);
            writeResponse(requestId, true,
                count > 0 ? "Microphone level " + extra.opt("levelDb") + " dB (peak " + extra.opt("peakDb") + " dB)"
                    : "Microphone returned no samples", extra);
        } catch (Exception e) {
            writeResponse(requestId, false, "Microphone test failed: " + e.getMessage(), null);
        } finally {
            recorder.release();
        }
    }

    private void clearAudioRoute(String requestId) {
        AudioManager am = audioManager();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                am.clearCommunicationDevice();
            } catch (Exception ignored) {
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                //noinspection deprecation
                am.stopBluetoothSco();
            } catch (Exception ignored) {
            }
        }
        try {
            am.setMode(AudioManager.MODE_NORMAL);
        } catch (Exception ignored) {
        }
        writeResponse(requestId, true, "Automatic audio routing restored", null);
    }

    // ------------------------------------------------------------------- wifi

    private WifiManager wifiManager() {
        return (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
    }

    private void updateScanResults() {
        try {
            WifiManager wm = wifiManager();
            @SuppressLint("MissingPermission")
            List<ScanResult> results = wm.getScanResults();
            JSONArray array = new JSONArray();
            if (results != null) {
                for (ScanResult result : results) {
                    if (result.SSID == null || result.SSID.isEmpty())
                        continue;
                    JSONObject entry = new JSONObject();
                    entry.put("ssid", result.SSID);
                    entry.put("bssid", result.BSSID);
                    entry.put("level", result.level);
                    entry.put("frequency", result.frequency);
                    String caps = result.capabilities != null ? result.capabilities : "";
                    entry.put("security", caps.contains("EAP") ? "enterprise" : (caps.contains("WPA") || caps.contains("RSN") ? "wpa" : "open"));
                    array.put(entry);
                }
            }
            scanResults = array;
        } catch (Exception e) {
            Log.w(LOG_TAG, "Scan results unavailable", e);
        }
    }

    private void wifiScan(String requestId) {
        try {
            boolean started = wifiManager().startScan();
            writeResponse(requestId, true, started ? "Wi-Fi scan started" : "Wi-Fi scan already running or throttled by Android", null);
        } catch (Exception e) {
            writeResponse(requestId, false, "Wi-Fi scan failed: " + e.getMessage(), null);
        }
    }

    @SuppressLint("MissingPermission")
    private void wifiConnect(String requestId, String ssid, String passphrase, String security) {
        if (ssid == null || ssid.isEmpty()) {
            writeResponse(requestId, false, "No SSID given", null);
            return;
        }
        WifiManager wm = wifiManager();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiNetworkSuggestion.Builder builder = new WifiNetworkSuggestion.Builder().setSsid(ssid);
                if ("wpa3".equals(security))
                    builder.setWpa3Passphrase(passphrase);
                else if (!"open".equals(security) && passphrase != null && !passphrase.isEmpty())
                    builder.setWpa2Passphrase(passphrase);
                int status = wm.addNetworkSuggestions(Collections.singletonList(builder.build()));
                boolean ok = status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS;
                writeResponse(requestId, ok, ok
                    ? "Connection request for " + ssid + " submitted; approve it in the system dialog, then watch the Wi-Fi status here"
                    : "Android rejected the Wi-Fi suggestion (status " + status + ")", null);
            } else {
                //noinspection deprecation
                WifiConfiguration config = new WifiConfiguration();
                //noinspection deprecation
                config.SSID = "\"" + ssid + "\"";
                if (passphrase == null || passphrase.isEmpty() || "open".equals(security)) {
                    //noinspection deprecation
                    config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
                } else {
                    //noinspection deprecation
                    config.preSharedKey = "\"" + passphrase + "\"";
                }
                //noinspection deprecation
                int netId = wm.addNetwork(config);
                //noinspection deprecation
                boolean enabled = netId != -1 && wm.enableNetwork(netId, true);
                //noinspection deprecation
                if (enabled) wm.reconnect();
                writeResponse(requestId, enabled, enabled ? "Connecting to " + ssid : "Could not add Wi-Fi network", null);
            }
        } catch (Exception e) {
            writeResponse(requestId, false, "Wi-Fi connect failed: " + e.getMessage(), null);
        }
    }

    @SuppressLint("MissingPermission")
    private void wifiDisconnect(String requestId) {
        WifiManager wm = wifiManager();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                int status = wm.removeNetworkSuggestions(new ArrayList<>());
                writeResponse(requestId, status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS,
                    "Removed suggested Wi-Fi networks (status " + status + "); Android may stay connected to a saved network", null);
            } else {
                //noinspection deprecation
                WifiInfo info = wm.getConnectionInfo();
                //noinspection deprecation
                boolean removed = info != null && wm.disableNetwork(info.getNetworkId());
                writeResponse(requestId, removed, removed ? "Wi-Fi network disabled" : "Could not disable current Wi-Fi network", null);
            }
        } catch (Exception e) {
            writeResponse(requestId, false, "Wi-Fi disconnect failed: " + e.getMessage(), null);
        }
    }

    @SuppressLint("MissingPermission")
    private void wifiForget(String requestId, String ssid) {
        WifiManager wm = wifiManager();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                List<WifiNetworkSuggestion> suggestions = wm.getNetworkSuggestions();
                List<WifiNetworkSuggestion> toRemove = new ArrayList<>();
                if (suggestions != null)
                    for (WifiNetworkSuggestion suggestion : suggestions)
                        if (ssid.equals(suggestion.getSsid()))
                            toRemove.add(suggestion);
                if (toRemove.isEmpty()) {
                    writeResponse(requestId, false, "No NativeDesk-saved Wi-Fi network named " + ssid + " to forget", null);
                    return;
                }
                int status = wm.removeNetworkSuggestions(toRemove);
                writeResponse(requestId, status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS,
                    "Forgot Wi-Fi network " + ssid + (status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS ? "" : " (status " + status + ")"), null);
            } else {
                //noinspection deprecation
                boolean removed = false;
                //noinspection deprecation
                for (WifiConfiguration config : wm.getConfiguredNetworks())
                    if (config.SSID != null && config.SSID.replace("\"", "").equals(ssid)) {
                        //noinspection deprecation
                        removed = wm.removeNetwork(config.networkId) || removed;
                    }
                writeResponse(requestId, removed, removed ? "Forgot Wi-Fi network " + ssid : "Network not found among saved networks", null);
            }
        } catch (Exception e) {
            writeResponse(requestId, false, "Forget failed: " + e.getMessage(), null);
        }
    }

    /** Full Android Wi-Fi management surface: the system panel/settings page. */
    private void wifiOpenSettings(String requestId) {
        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                intent = new Intent(Settings.Panel.ACTION_WIFI);
            } else {
                intent = new Intent(Settings.ACTION_WIFI_SETTINGS);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            writeResponse(requestId, true, "Android Wi-Fi settings opened on the device", null);
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_WIFI_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(fallback);
                writeResponse(requestId, true, "Android Wi-Fi settings opened on the device", null);
            } catch (Exception fallbackError) {
                writeResponse(requestId, false, "Could not open Wi-Fi settings: " + fallbackError.getMessage(), null);
            }
        }
    }

    private JSONObject passkeyStatus() {
        JSONObject passkey = new JSONObject();
        try {
            passkey.put("socket", NativeDeskPasskeyBridge.socketPath(this));
            passkey.put("available", NativeDeskPasskeyBridge.isAvailable(this));
            passkey.put("protocol", "CTAP2 length-prefixed frames over the Unix socket; Android Credential Manager performs registration/assertion");
        } catch (Exception e) {
            try {
                passkey.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return passkey;
    }

    // ----------------------------------------------------------------- secrets
    // Native secrets vault: values are AES-GCM encrypted with a key held in
    // the AndroidKeyStore (hardware-backed where the device supports it);
    // only ciphertext + metadata ever touches disk. Desktop apps reach it
    // through the bridge actions below (same protocol as everything else).

    private static final String SECRET_KEY_ALIAS = "nativedesk-secrets-v1";

    private File vaultFile() {
        return new File(new File(getFilesDir(), "home"), ".nativedesk/secrets.vault.json");
    }

    private SecretKey secretKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        SecretKey existing = (SecretKey) keyStore.getKey(SECRET_KEY_ALIAS, null);
        if (existing != null)
            return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(SECRET_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build();
        generator.init(spec);
        return generator.generateKey();
    }

    private JSONObject loadVault() {
        try {
            File vault = vaultFile();
            if (vault.isFile())
                return new JSONObject(readFile(vault));
        } catch (Exception e) {
            Log.w(LOG_TAG, "Vault load failed, starting empty", e);
        }
        JSONObject vault = new JSONObject();
        try {
            vault.put("entries", new JSONArray());
        } catch (Exception ignored) {
        }
        return vault;
    }

    private void saveVault(JSONObject vault) throws Exception {
        File parent = vaultFile().getParentFile();
        if (parent != null)
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        writeAtomic(vaultFile(), vault.toString());
    }

    private static JSONObject findEntry(JSONArray entries, String service, String account) {
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry != null && service.equals(entry.optString("service")) && account.equals(entry.optString("account")))
                return entry;
        }
        return null;
    }

    private void secretSet(String requestId, JSONObject json) {
        String service = json.optString("service");
        String account = json.optString("account");
        if (service.isEmpty() || account.isEmpty() || !json.has("value")) {
            writeResponse(requestId, false, "secret_set needs service, account and value", null);
            return;
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey());
            byte[] ciphertext = cipher.doFinal(json.optString("value").getBytes(StandardCharsets.UTF_8));
            JSONObject vault = loadVault();
            JSONArray entries = vault.optJSONArray("entries");
            if (entries == null) {
                entries = new JSONArray();
                vault.put("entries", entries);
            }
            JSONObject entry = findEntry(entries, service, account);
            long now = System.currentTimeMillis();
            if (entry == null) {
                entry = new JSONObject();
                entry.put("service", service);
                entry.put("account", account);
                entry.put("created", now);
                entries.put(entry);
            }
            entry.put("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
            entry.put("data", Base64.encodeToString(ciphertext, Base64.NO_WRAP));
            entry.put("updated", now);
            saveVault(vault);
            writeResponse(requestId, true, "Saved secret " + service + " / " + account + " to the NativeDesk vault", null);
        } catch (Exception e) {
            writeResponse(requestId, false, "Saving secret failed: " + e.getMessage(), null);
        }
    }

    private void secretGet(String requestId, String service, String account) {
        try {
            JSONObject entry = findEntry(loadVault().optJSONArray("entries") != null
                ? loadVault().optJSONArray("entries") : new JSONArray(), service, account);
            if (entry == null) {
                writeResponse(requestId, false, "No secret for " + service + " / " + account, null);
                return;
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey(),
                new GCMParameterSpec(128, Base64.decode(entry.optString("iv"), Base64.NO_WRAP)));
            byte[] plain = cipher.doFinal(Base64.decode(entry.optString("data"), Base64.NO_WRAP));
            JSONObject extra = new JSONObject();
            extra.put("value", new String(plain, StandardCharsets.UTF_8));
            writeResponse(requestId, true, "Secret retrieved", extra);
        } catch (Exception e) {
            writeResponse(requestId, false, "Reading secret failed: " + e.getMessage(), null);
        }
    }

    private void secretList(String requestId) {
        try {
            JSONObject extra = new JSONObject();
            extra.put("entries", secretMetadata());
            writeResponse(requestId, true, "ok", extra);
        } catch (Exception e) {
            writeResponse(requestId, false, "Listing secrets failed: " + e.getMessage(), null);
        }
    }

    private void secretDelete(String requestId, String service, String account) {
        try {
            JSONObject vault = loadVault();
            JSONArray entries = vault.optJSONArray("entries");
            JSONArray kept = new JSONArray();
            boolean removed = false;
            if (entries != null)
                for (int i = 0; i < entries.length(); i++) {
                    JSONObject entry = entries.optJSONObject(i);
                    if (entry != null && service.equals(entry.optString("service")) && account.equals(entry.optString("account"))) {
                        removed = true;
                    } else if (entry != null) {
                        kept.put(entry);
                    }
                }
            vault.put("entries", kept);
            saveVault(vault);
            writeResponse(requestId, removed, removed ? "Deleted secret " + service + " / " + account : "No such secret", null);
        } catch (Exception e) {
            writeResponse(requestId, false, "Deleting secret failed: " + e.getMessage(), null);
        }
    }

    private JSONArray secretMetadata() {
        JSONArray metadata = new JSONArray();
        JSONArray entries = loadVault().optJSONArray("entries");
        if (entries != null)
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null)
                    continue;
                JSONObject item = new JSONObject();
                try {
                    item.put("service", entry.optString("service"));
                    item.put("account", entry.optString("account"));
                    item.put("created", entry.optLong("created"));
                    item.put("updated", entry.optLong("updated"));
                } catch (Exception ignored) {
                }
                metadata.put(item);
            }
        return metadata;
    }

    private JSONObject secretStatus() {
        JSONObject status = new JSONObject();
        try {
            status.put("count", secretMetadata().length());
            status.put("algorithm", "AES-256-GCM, key in AndroidKeyStore");
        } catch (Exception e) {
            try {
                status.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return status;
    }

    private void wifiSetEnabled(String requestId, boolean enabled) {
        try {
            //noinspection deprecation
            boolean result = wifiManager().setWifiEnabled(enabled);
            writeResponse(requestId, result, result
                ? (enabled ? "Wi-Fi turned on" : "Wi-Fi turned off")
                : "Android did not change Wi-Fi from here (Android " + Build.VERSION.RELEASE +
                  " restricts apps from toggling Wi-Fi; use Android Settings)", null);
        } catch (Exception e) {
            writeResponse(requestId, false, "Wi-Fi toggle failed: " + e.getMessage(), null);
        }
    }

    // ----------------------------------------------------------------- camera

    private void cameraCapture(String requestId, String cameraId, String facing) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            writeResponse(requestId, false, "Camera permission is not granted. Use Grant camera in NativeDesk Settings first.", null);
            return;
        }
        new CameraCapture(requestId, cameraId, facing).start();
    }

    private final class CameraCapture {
        private final String requestId;
        private final String requestedId;
        private final String facing;
        private HandlerThread cameraThread;
        private Handler cameraHandler;
        private CameraDevice device;
        private ImageReader reader;
        private boolean finished = false;
        private final Runnable timeout = () -> finish(false, "Camera capture timed out", null);

        CameraCapture(String requestId, String cameraId, String facing) {
            this.requestId = requestId;
            this.requestedId = cameraId;
            this.facing = facing;
        }

        void start() {
            cameraThread = new HandlerThread("nativedesk-camera");
            cameraThread.start();
            cameraHandler = new Handler(cameraThread.getLooper());
            cameraHandler.postDelayed(timeout, 20_000);
            try {
                openChosenCamera();
            } catch (Exception e) {
                finish(false, "Camera open failed: " + e.getMessage(), null);
            }
        }

        private void openChosenCamera() throws CameraAccessException {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            String chosen = requestedId;
            if (chosen == null || chosen.isEmpty()) {
                int wanted = "front".equals(facing) ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
                for (String id : manager.getCameraIdList()) {
                    CameraCharacteristics chars = manager.getCameraCharacteristics(id);
                    Integer lensFacing = chars.get(CameraCharacteristics.LENS_FACING);
                    if (lensFacing != null && lensFacing == wanted) {
                        chosen = id;
                        break;
                    }
                }
                if (chosen == null && manager.getCameraIdList().length > 0)
                    chosen = manager.getCameraIdList()[0];
            }
            if (chosen == null) {
                finish(false, "No camera found on this device", null);
                return;
            }
            CameraCharacteristics chars = manager.getCameraCharacteristics(chosen);
            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes = map != null ? map.getOutputSizes(ImageFormat.JPEG) : null;
            Size best = null;
            long bestArea = 0;
            if (sizes != null)
                for (Size size : sizes) {
                    long area = (long) size.getWidth() * size.getHeight();
                    if (area > bestArea) {
                        bestArea = area;
                        best = size;
                    }
                }
            if (best == null) best = new Size(1280, 960);
            reader = ImageReader.newInstance(best.getWidth(), best.getHeight(), ImageFormat.JPEG, 1);
            reader.setOnImageAvailableListener(this::onImageAvailable, cameraHandler);
            manager.openCamera(chosen, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(@NonNull CameraDevice opened) {
                    device = opened;
                    createSession(chars);
                }

                @Override
                public void onDisconnected(@NonNull CameraDevice disconnected) {
                    disconnected.close();
                    finish(false, "Camera disconnected", null);
                }

                @Override
                public void onError(@NonNull CameraDevice errorDevice, int error) {
                    errorDevice.close();
                    finish(false, "Camera error " + error, null);
                }
            }, cameraHandler);
        }

        private void createSession(CameraCharacteristics chars) {
            try {
                CaptureRequest.Builder builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                builder.addTarget(reader.getSurface());
                Integer orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
                if (orientation != null)
                    builder.set(CaptureRequest.JPEG_ORIENTATION, orientation);
                Boolean flashAvailable = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (flashAvailable != null && flashAvailable)
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH);
                device.createCaptureSession(Collections.singletonList(reader.getSurface()), new CameraCaptureSession.StateCallback() {
                    @Override
                    public void onConfigured(@NonNull CameraCaptureSession session) {
                        try {
                            session.capture(builder.build(), null, cameraHandler);
                        } catch (Exception e) {
                            finish(false, "Capture failed: " + e.getMessage(), null);
                        }
                    }

                    @Override
                    public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                        finish(false, "Camera session failed", null);
                    }
                }, cameraHandler);
            } catch (Exception e) {
                finish(false, "Camera session failed: " + e.getMessage(), null);
            }
        }

        private void onImageAvailable(ImageReader imageReader) {
            Image image = null;
            try {
                image = imageReader.acquireLatestImage();
                if (image == null)
                    return;
                java.nio.ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                File dir = new File(new File(getFilesDir(), "home"), "Pictures/NativeDesk");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                String name = "NDCamera-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".jpg";
                File out = new File(dir, name);
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(bytes);
                }
                JSONObject extra = new JSONObject();
                extra.put("path", out.getAbsolutePath());
                extra.put("fileName", name);
                finish(true, "Photo saved to " + out.getAbsolutePath(), extra);
            } catch (Exception e) {
                finish(false, "Saving photo failed: " + e.getMessage(), null);
            } finally {
                if (image != null)
                    image.close();
            }
        }

        private void finish(boolean ok, String message, JSONObject extra) {
            if (finished)
                return;
            finished = true;
            if (cameraHandler != null)
                cameraHandler.removeCallbacks(timeout);
            try {
                if (device != null) device.close();
            } catch (Exception ignored) {
            }
            try {
                if (reader != null) reader.close();
            } catch (Exception ignored) {
            }
            if (cameraThread != null)
                cameraThread.quitSafely();
            writeResponse(requestId, ok, message, extra);
        }
    }

    // ------------------------------------------------------------------ status

    private void maybeWriteStatus() {
        long now = System.currentTimeMillis();
        if (now - lastStatusWrite < 5000 && !lastStatusJson.isEmpty())
            return;
        try {
            String json = buildStatus().toString();
            if (!json.equals(lastStatusJson) || now - lastStatusWrite >= 15000) {
                writeAtomic(statusFile(), json);
                lastStatusJson = json;
                lastStatusWrite = now;
            }
        } catch (Exception e) {
            Log.w(LOG_TAG, "Status build failed", e);
        }
    }

    private JSONObject buildStatus() {
        JSONObject root = new JSONObject();
        try {
            root.put("ts", System.currentTimeMillis());
            root.put("bridgeVersion", 1);
            root.put("audio", audioStatus());
            root.put("network", networkStatus());
            root.put("wifi", wifiStatus());
            root.put("cameras", cameraStatus());
            root.put("battery", batteryStatus());
            root.put("permissions", permissionStatus());
            root.put("passkey", passkeyStatus());
            root.put("secrets", secretStatus());
        } catch (Exception e) {
            try {
                root.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return root;
    }

    private JSONObject audioStatus() {
        JSONObject audio = new JSONObject();
        AudioManager am = audioManager();
        try {
            JSONArray inputs = new JSONArray();
            for (AudioDeviceInfo info : am.getDevices(AudioManager.GET_DEVICES_INPUTS))
                inputs.put(audioDeviceToJson(info));
            JSONArray outputs = new JSONArray();
            for (AudioDeviceInfo info : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
                outputs.put(audioDeviceToJson(info));
            audio.put("inputs", inputs);
            audio.put("outputs", outputs);
            audio.put("mode", am.getMode());
            AudioDeviceInfo comm = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    comm = am.getCommunicationDevice();
                } catch (Exception ignored) {
                }
            }
            if (comm != null)
                audio.put("communicationDevice", audioDeviceToJson(comm));
            boolean scoOn = false;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                try {
                    //noinspection deprecation
                    scoOn = am.isBluetoothScoOn();
                } catch (Exception ignored) {
                }
            } else if (comm != null) {
                scoOn = comm.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || comm.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET;
            }
            audio.put("bluetoothScoOn", scoOn);
            audio.put("musicActive", am.isMusicActive());
        } catch (Exception e) {
            try {
                audio.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return audio;
    }

    @SuppressLint("MissingPermission")
    private JSONObject wifiStatus() {
        JSONObject wifi = new JSONObject();
        WifiManager wm = wifiManager();
        try {
            wifi.put("enabled", wm.isWifiEnabled());
            wifi.put("state", wm.getWifiState());
            //noinspection deprecation
            WifiInfo info = wm.getConnectionInfo();
            if (info != null) {
                String ssid = info.getSSID();
                wifi.put("ssid", ssid != null ? ssid.replace("\"", "") : "");
                wifi.put("bssid", info.getBSSID());
                //noinspection deprecation
                int ip = info.getIpAddress();
                wifi.put("ip", ip == 0 ? "" : String.format(Locale.US, "%d.%d.%d.%d", ip & 0xff, (ip >> 8) & 0xff, (ip >> 16) & 0xff, (ip >> 24) & 0xff));
                wifi.put("rssi", info.getRssi());
                wifi.put("linkSpeedMbps", info.getLinkSpeed());
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1)
                    wifi.put("frequencyMHz", info.getFrequency());
            }
            wifi.put("scanResults", scanResults);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                JSONArray suggestions = new JSONArray();
                try {
                    List<WifiNetworkSuggestion> own = wm.getNetworkSuggestions();
                    if (own != null)
                        for (WifiNetworkSuggestion suggestion : own) {
                            JSONObject item = new JSONObject();
                            item.put("ssid", suggestion.getSsid());
                            suggestions.put(item);
                        }
                } catch (Exception ignored) {
                }
                wifi.put("suggestions", suggestions);
            }
        } catch (Exception e) {
            try {
                wifi.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return wifi;
    }

    private JSONObject networkStatus() {
        JSONObject network = new JSONObject();
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network active = cm.getActiveNetwork();
            JSONArray transports = new JSONArray();
            if (active != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                if (caps != null) {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports.put("wifi");
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.put("cellular");
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.put("ethernet");
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports.put("vpn");
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) transports.put("bluetooth");
                    network.put("validated", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
                }
                android.net.LinkProperties link = cm.getLinkProperties(active);
                if (link != null) {
                    if (!link.getDnsServers().isEmpty())
                        network.put("dns", link.getDnsServers().get(0).getHostAddress());
                    for (android.net.RouteInfo route : link.getRoutes())
                        if (route.getGateway() != null && !route.getGateway().toString().equals("0.0.0.0")) {
                            network.put("gateway", route.getGateway().getHostAddress());
                            break;
                        }
                }
            }
            network.put("transports", transports);
        } catch (Exception e) {
            try {
                network.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return network;
    }

    private JSONArray cameraStatus() {
        JSONArray cameras = new JSONArray();
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics chars = manager.getCameraCharacteristics(id);
                JSONObject camera = new JSONObject();
                camera.put("id", id);
                Integer lens = chars.get(CameraCharacteristics.LENS_FACING);
                camera.put("facing", lens == null ? "unknown" : lens == CameraCharacteristics.LENS_FACING_FRONT ? "front" : lens == CameraCharacteristics.LENS_FACING_BACK ? "back" : "external");
                Boolean flash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                camera.put("flash", flash != null && flash);
                StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                Size[] sizes = map != null ? map.getOutputSizes(ImageFormat.JPEG) : null;
                if (sizes != null && sizes.length > 0) {
                    Size best = sizes[0];
                    for (Size size : sizes)
                        if ((long) size.getWidth() * size.getHeight() > (long) best.getWidth() * best.getHeight())
                            best = size;
                    camera.put("maxJpeg", new JSONArray().put(best.getWidth()).put(best.getHeight()));
                }
                cameras.put(camera);
            }
        } catch (Exception e) {
            Log.w(LOG_TAG, "Camera status failed", e);
        }
        return cameras;
    }

    private JSONObject batteryStatus() {
        JSONObject battery = new JSONObject();
        try {
            Intent sticky = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky != null) {
                int level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                battery.put("level", scale > 0 ? (level * 100 / scale) : -1);
                battery.put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL);
                battery.put("status", status);
            }
        } catch (Exception e) {
            try {
                battery.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return battery;
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private JSONObject permissionStatus() {
        JSONObject permissions = new JSONObject();
        try {
            permissions.put("camera", granted(Manifest.permission.CAMERA));
            permissions.put("recordAudio", granted(Manifest.permission.RECORD_AUDIO));
            permissions.put("postNotifications", Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(Manifest.permission.POST_NOTIFICATIONS));
            permissions.put("accessFineLocation", granted(Manifest.permission.ACCESS_FINE_LOCATION));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                permissions.put("nearbyWifiDevices", granted(Manifest.permission.NEARBY_WIFI_DEVICES));
            permissions.put("readMediaImages", Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ? granted(Manifest.permission.READ_MEDIA_IMAGES) : granted(Manifest.permission.READ_EXTERNAL_STORAGE));
        } catch (Exception e) {
            try {
                permissions.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return permissions;
    }
}
