package com.termux.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.x11.BuildConfig as X11BuildConfig
import com.termux.x11.R as LorieR
import com.termux.x11.LorieApp
import com.termux.x11.Prefs
import com.termux.x11.utils.KeyInterceptor
import java.io.File
import kotlin.math.roundToInt

/**
 * NativeDesk X11/display settings, redesigned in the same Compose/Material3
 * language as the setup screens. Edits the exact same SharedPreferences keys
 * as the legacy PreferenceFragment UI (which now forwards here), through the
 * generated [Prefs] objects, and broadcasts ACTION_PREFERENCES_CHANGED after
 * every change so a running display applies it immediately.
 */
class NativeDeskX11PreferencesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        NativeDeskDeviceBridge.start(applicationContext)
        val prefs = (applicationContext as LorieApp).getPrefs(this)
        setContent {
            NativeDeskSetupTheme {
                NativeDeskX11SettingsScreen(prefs, onBack = { finish() })
            }
        }
    }
}

@Composable
private fun NativeDeskX11SettingsScreen(prefs: Prefs, onBack: () -> Unit) {
    val context = LocalContext.current
    var epoch by remember { mutableIntStateOf(0) }
    var showA11yDialog by remember { mutableStateOf(false) }
    var showTermuxProperties by remember { mutableStateOf(false) }
    var showMirrorDialog by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme

    fun changed(key: String) {
        val intent = Intent("com.termux.x11.ACTION_PREFERENCES_CHANGED")
        intent.putExtra("key", key)
        intent.putExtra("fromBroadcast", true)
        intent.setPackage(context.packageName)
        context.sendBroadcast(intent)
        epoch++
    }

    // Read once per epoch so conditional rows recompose after any write.
    @Suppress("UNUSED_EXPRESSION") val epochRead = epoch
    val resMode = prefs.displayResolutionMode.get()
    val touchMode = "1"
    val exactOrCustom = resMode == "exact" || resMode == "custom"
    val autoA11y = prefs.enableAccessibilityServiceAutomatically.get()
    val dexCapture = prefs.dexMetaKeyCapture.get()
    val intercepting = dexCapture || autoA11y || KeyInterceptor.isLaunched()
    val notifPermissionDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { epoch++ }
    val systemTimeoutMs = remember(epoch) {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0)
    }

    Column(
        Modifier.fillMaxSize().background(scheme.background).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).background(scheme.surfaceVariant)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = scheme.onSurface)
                }
                Spacer(Modifier.size(16.dp))
                Image(painterResource(R.drawable.ic_nativedesk), null, Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Fit)
                Spacer(Modifier.size(12.dp))
                Text(stringResource(LorieR.string.lorie_pref_main) + " settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium, color = scheme.onBackground)
            }
            Spacer(Modifier.height(8.dp))
            Text("Display, pointer, keyboard and gesture settings for the built-in X11 display. Changes apply immediately.", color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(20.dp))

            Section(stringResource(LorieR.string.lorie_pref_output)) {
                ChoiceRow(stringResource(LorieR.string.lorie_pref_displayResolutionMode), prefs.displayResolutionMode.getEntries(), prefs.displayResolutionMode.getValues(), resMode) {
                    prefs.displayResolutionMode.put(it); changed("displayResolutionMode")
                }
                if (resMode == "scaled") {
                    key(epoch) {
                        SliderRow(stringResource(LorieR.string.lorie_pref_displayScale), prefs.displayScale.get(), 30, 300, 10) {
                            val snapped = ((it + 5) / 10) * 10
                            prefs.putInt("displayScale", snapped); changed("displayScale")
                        }
                    }
                }
                if (resMode == "exact") {
                    ChoiceRow(stringResource(LorieR.string.lorie_pref_displayResolutionExact), prefs.displayResolutionExact.getEntries(), prefs.displayResolutionExact.getValues(), prefs.displayResolutionExact.get()) {
                        prefs.displayResolutionExact.put(it); changed("displayResolutionExact")
                    }
                }
                if (resMode == "custom") {
                    TextPrefRow(stringResource(LorieR.string.lorie_pref_displayResolutionCustom), prefs.displayResolutionCustom.get(), singleLine = true) { value ->
                        val parts = value.trim().split("x")
                        val valid = parts.size == 2 && parts.all { it.trim().toIntOrNull()?.let { dim -> dim > 0 } == true }
                        if (!valid) {
                            Toast.makeText(context, "Wrong resolution format", Toast.LENGTH_SHORT).show()
                            false
                        } else {
                            prefs.displayResolutionCustom.put(value.trim()); changed("displayResolutionCustom"); true
                        }
                    }
                }
                ChoiceRow(stringResource(LorieR.string.lorie_pref_displayFilteringMode), prefs.displayFilteringMode.getEntries(), prefs.displayFilteringMode.getValues(), prefs.displayFilteringMode.get()) {
                    prefs.displayFilteringMode.put(it); changed("displayFilteringMode")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_displayStretch), stringResource(LorieR.string.lorie_pref_summary_requiresExactOrCustom), prefs.displayStretch.get(), exactOrCustom) {
                    prefs.displayStretch.put(it); changed("displayStretch")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_adjustResolution), stringResource(LorieR.string.lorie_pref_summary_requiresExactOrCustom), prefs.adjustResolution.get(), exactOrCustom) {
                    prefs.adjustResolution.put(it); changed("adjustResolution")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_Reseed), stringResource(LorieR.string.lorie_pref_Reseed_summary), prefs.Reseed.get()) {
                    prefs.Reseed.put(it); changed("Reseed")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_PIP), stringResource(LorieR.string.lorie_pref_PIP_summary), prefs.PIP.get()) {
                    prefs.PIP.put(it); changed("PIP")
                }
                ChoiceRow(stringResource(LorieR.string.lorie_pref_screenIdleTimeout), prefs.screenIdleTimeout.getEntries(), prefs.screenIdleTimeout.getValues(), prefs.screenIdleTimeout.get()) {
                    prefs.screenIdleTimeout.put(it); changed("screenIdleTimeout")
                }
                val idleMode = prefs.screenIdleTimeout.get()
                if (idleMode != "never" && idleMode != "system") {
                    val idleMs = idleMode.toLongOrNull()?.times(60_000L)
                    if (idleMs != null && systemTimeoutMs > idleMs) {
                        Text(
                            stringResource(LorieR.string.lorie_pref_summary_screenIdleTimeoutConflict, formatTimeout(systemTimeoutMs.toLong())),
                            Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            color = scheme.error, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                RegistryRows(prefs, PreferenceSection.DISPLAY, setOf(
                    "displayResolutionMode", "displayScale", "displayResolutionExact",
                    "displayResolutionCustom", "displayFilteringMode", "adjustResolution",
                    "displayStretch", "Reseed", "PIP", "screenIdleTimeout",
                ), ::changed)
            }

            Section(stringResource(LorieR.string.lorie_pref_pointer)) {
                SwitchRow(stringResource(LorieR.string.lorie_pref_scaleTouchpad), stringResource(LorieR.string.lorie_pref_summary_requiresTrackpadAndNative), prefs.scaleTouchpad.get(), touchMode == "1" && resMode != "native") {
                    prefs.scaleTouchpad.put(it); changed("scaleTouchpad")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_zoomFollowsCursor), null, prefs.zoomFollowsCursor.get()) {
                    prefs.zoomFollowsCursor.put(it); changed("zoomFollowsCursor")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_invertScrolling), stringResource(LorieR.string.lorie_pref_invertScrolling_summary), prefs.invertScrolling.get()) {
                    prefs.invertScrolling.put(it); changed("invertScrolling")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_showMouseHelper), stringResource(LorieR.string.lorie_pref_showMouseHelper_summary), prefs.showMouseHelper.get(), touchMode == "1") {
                    prefs.showMouseHelper.put(it); changed("showMouseHelper")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_pointerCapture), stringResource(LorieR.string.lorie_pref_pointerCapture_summary), prefs.pointerCapture.get()) {
                    prefs.pointerCapture.put(it); changed("pointerCapture")
                }
                ChoiceRow(stringResource(LorieR.string.lorie_pref_transformCapturedPointer), prefs.transformCapturedPointer.getEntries(), prefs.transformCapturedPointer.getValues(), prefs.transformCapturedPointer.get()) {
                    prefs.transformCapturedPointer.put(it); changed("transformCapturedPointer")
                }
                key(epoch) {
                    SliderRow(stringResource(LorieR.string.lorie_pref_capturedPointerSpeedFactor), prefs.capturedPointerSpeedFactor.get(), 1, 300) {
                        prefs.putInt("capturedPointerSpeedFactor", it); changed("capturedPointerSpeedFactor")
                    }
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_ignoreGamepadEvents), stringResource(LorieR.string.lorie_pref_ignoreGamepadEvents_summary), prefs.ignoreGamepadEvents.get()) {
                    prefs.ignoreGamepadEvents.put(it); changed("ignoreGamepadEvents")
                }
                RegistryRows(prefs, PreferenceSection.POINTER, setOf(
                    "touchMode", "scaleTouchpad", "zoomFollowsCursor", "invertScrolling", "showMouseHelper",
                    "pointerCapture", "transformCapturedPointer", "capturedPointerSpeedFactor",
                    "showStylusClickOverride", "stylusIsMouse", "stylusButtonContactModifierMode",
                    "ignoreGamepadEvents",
                ), ::changed)
            }

            Section("Stylus") {
                RegistryRows(prefs, PreferenceSection.STYLUS, emptySet(), ::changed)
            }

            Section(stringResource(LorieR.string.lorie_pref_kbd)) {
                SwitchRow("On-screen keyboard", "Optional app-owned keyboard. Off by default; it never opens the system IME.", prefs.onscreenKeyboard.get()) {
                    prefs.onscreenKeyboard.put(it); changed("onscreenKeyboard")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_preferScancodes), stringResource(LorieR.string.lorie_pref_preferScancodes_summary), prefs.preferScancodes.get()) {
                    prefs.preferScancodes.put(it); changed("preferScancodes")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_hardwareKbdScancodesWorkaround), stringResource(LorieR.string.lorie_pref_hardwareKbdScancodesWorkaround_summary), prefs.hardwareKbdScancodesWorkaround.get()) {
                    prefs.hardwareKbdScancodesWorkaround.put(it); changed("hardwareKbdScancodesWorkaround")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_dexMetaKeyCapture), stringResource(LorieR.string.lorie_pref_dexMetaKeyCapture_summary), dexCapture, !autoA11y) {
                    prefs.dexMetaKeyCapture.put(it); changed("dexMetaKeyCapture")
                }
                ActionRow(stringResource(LorieR.string.lorie_pref_enableAccessibilityService), stringResource(LorieR.string.lorie_pref_enableAccessibilityService_summary)) {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_enableAccessibilityServiceAutomatically), stringResource(LorieR.string.lorie_pref_enableAccessibilityServiceAutomatically_summary), autoA11y, !dexCapture) { value ->
                    if (!value) {
                        KeyInterceptor.shutdown(false)
                        prefs.enableAccessibilityServiceAutomatically.put(false); changed("enableAccessibilityServiceAutomatically")
                    } else if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) {
                        showA11yDialog = true; epoch++
                    } else {
                        prefs.enableAccessibilityServiceAutomatically.put(true); changed("enableAccessibilityServiceAutomatically")
                    }
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_pauseKeyInterceptingWithEsc), null, prefs.pauseKeyInterceptingWithEsc.get(), intercepting) {
                    prefs.pauseKeyInterceptingWithEsc.put(it); changed("pauseKeyInterceptingWithEsc")
                }
                SwitchRow(stringResource(LorieR.string.lorie_pref_filterOutWinkey), stringResource(LorieR.string.lorie_pref_filterOutWinkey_summary), prefs.filterOutWinkey.get(), autoA11y || KeyInterceptor.isLaunched()) {
                    prefs.filterOutWinkey.put(it); changed("filterOutWinkey")
                }
                RegistryRows(prefs, PreferenceSection.KEYBOARD, setOf(
                    "onscreenKeyboard", "preferScancodes", "hardwareKbdScancodesWorkaround",
                    "dexMetaKeyCapture", "enableAccessibilityService",
                    "enableAccessibilityServiceAutomatically", "pauseKeyInterceptingWithEsc",
                    "filterOutWinkey",
                ), ::changed)
            }

            Section(stringResource(LorieR.string.lorie_pref_userActions)) {
                ChoiceRow(stringResource(LorieR.string.lorie_pref_swipeUpAction), prefs.swipeUpAction.getEntries(), prefs.swipeUpAction.getValues(), prefs.swipeUpAction.get()) { prefs.swipeUpAction.put(it); changed("swipeUpAction") }
                ChoiceRow(stringResource(LorieR.string.lorie_pref_volumeUpAction), prefs.volumeUpAction.getEntries(), prefs.volumeUpAction.getValues(), prefs.volumeUpAction.get()) { prefs.volumeUpAction.put(it); changed("volumeUpAction") }
                ChoiceRow(stringResource(LorieR.string.lorie_pref_volumeDownAction), prefs.volumeDownAction.getEntries(), prefs.volumeDownAction.getValues(), prefs.volumeDownAction.get()) { prefs.volumeDownAction.put(it); changed("volumeDownAction") }
                ChoiceRow(stringResource(LorieR.string.lorie_pref_backButtonAction), prefs.backButtonAction.getEntries(), prefs.backButtonAction.getValues(), prefs.backButtonAction.get()) { prefs.backButtonAction.put(it); changed("backButtonAction") }
                ChoiceRow(stringResource(LorieR.string.lorie_pref_mediaKeysAction), prefs.mediaKeysAction.getEntries(), prefs.mediaKeysAction.getValues(), prefs.mediaKeysAction.get()) { prefs.mediaKeysAction.put(it); changed("mediaKeysAction") }
                RegistryRows(prefs, PreferenceSection.GESTURES, setOf(
                    "swipeUpAction", "volumeUpAction", "volumeDownAction", "backButtonAction",
                    "mediaKeysAction", "configureResponseToUserActions",
                ), ::changed)
            }

            Section("Notifications") {
                RegistryRows(prefs, PreferenceSection.NOTIFICATION, setOf("requestNotificationPermission"), ::changed)
                if (notifPermissionDenied) {
                    ActionRow(stringResource(LorieR.string.lorie_pref_requestNotificationPermission), null) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            Section("Secondary displays") {
                RegistryRows(prefs, PreferenceSection.SECONDARY, emptySet(), ::changed)
            }

            Section(stringResource(LorieR.string.lorie_pref_other)) {
                SwitchRow(stringResource(LorieR.string.lorie_pref_clipboardEnable), null, prefs.clipboardEnable.get()) {
                    prefs.clipboardEnable.put(it); changed("clipboardEnable")
                }
                if (notifPermissionDenied) {
                    ActionRow(stringResource(LorieR.string.lorie_pref_requestNotificationPermission), null) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                RegistryRows(prefs, PreferenceSection.OTHER, emptySet(), ::changed)
            }

            Section(PreferenceSection.TERMUX.title) {
                ActionRow("Termux app settings", "Terminal, shell and app preferences.") {
                    context.startActivity(Intent().setComponent(ComponentName(context, "com.termux.app.activities.SettingsActivity")))
                }
                ActionRow("Edit termux.properties", "Open the Termux properties editor.") {
                    showTermuxProperties = true
                }
                ActionRow("Change package mirror", "Rewrite the Termux package mirror and refresh indexes.") {
                    showMirrorDialog = true
                }
            }

            Section("About") {
                val versionInfo = remember {
                    val appVersion = try {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
                    } catch (e: Exception) {
                        ""
                    }
                    "NativeDesk $appVersion\nX11 display engine ${X11BuildConfig.VERSION_NAME} (${X11BuildConfig.COMMIT.take(12)})"
                }
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ic_nativedesk), null, Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.Fit)
                    Spacer(Modifier.size(16.dp))
                    Column {
                        Text("NativeDesk", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium, color = scheme.onSurface)
                        Text(versionInfo, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    }
                }
                ActionRow("Copy version info", null) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("NativeDesk version", versionInfo))
                    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                }
                ActionRow("Documentation", null) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Lamgerr/nativedesk")))
                }
                ActionRow("Report a bug", null) {
                    context.startActivity(Intent().setComponent(ComponentName(context, "com.termux.shared.activities.ReportActivity")))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showTermuxProperties) {
        TermuxPropertiesDialog(context) { showTermuxProperties = false; epoch++ }
    }
    if (showMirrorDialog) {
        MirrorDialog(context) { showMirrorDialog = false; epoch++ }
    }

    if (showA11yDialog) {
        AlertDialog(
            onDismissRequest = { showA11yDialog = false },
            title = { Text("Permission denied") },
            text = {
                Text(
                    "Android requires WRITE_SECURE_SETTINGS permission to start the accessibility service automatically.\n\n" +
                        "Please launch this command using ADB:\n" +
                        "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
                )
            },
            confirmButton = { TextButton(onClick = { showA11yDialog = false }) { Text("OK") } },
        )
    }
}


@Composable
private fun RegistryRows(
    prefs: Prefs,
    section: PreferenceSection,
    exclude: Set<String>,
    onChanged: (String) -> Unit,
) {
    PreferenceRegistry.forSection(section)
        .filter { it.key !in exclude }
        .forEach { spec ->
            val title = spec.title ?: preferenceTitle(spec.key)
            when (spec.kind) {
                PreferenceKind.BOOLEAN -> {
                    val current = prefs.getBoolean(spec.key, spec.defaultValue as? Boolean ?: false)
                    SwitchRow(title, null, current) {
                        prefs.putBoolean(spec.key, it)
                        onChanged(spec.key)
                    }
                }
                PreferenceKind.INT -> {
                    val current = prefs.getInt(spec.key, spec.defaultValue as? Int ?: 0)
                    SliderRow(title, current, spec.min, spec.max, spec.step) {
                        prefs.putInt(spec.key, it)
                        onChanged(spec.key)
                    }
                }
                PreferenceKind.STRING -> {
                    val current = prefs.getString(spec.key, spec.defaultValue as? String ?: "") ?: ""
                    TextPrefRow(title, current, singleLine = false) { value ->
                        prefs.putString(spec.key, value)
                        onChanged(spec.key)
                        true
                    }
                }
                PreferenceKind.LIST -> {
                    val preference = prefs.keys[spec.key]?.asList()
                    val entries = preference?.getEntries() ?: emptyArray()
                    val values = preference?.getValues() ?: emptyArray()
                    val current = prefs.getString(spec.key, spec.defaultValue as? String ?: "") ?: ""
                    if (entries.isNotEmpty() && values.isNotEmpty()) {
                        ChoiceRow(title, entries, values, current) {
                            prefs.putString(spec.key, it)
                            onChanged(spec.key)
                        }
                    }
                }
                PreferenceKind.ACTION, PreferenceKind.INFO -> Unit
            }
        }
}

private fun preferenceTitle(key: String): String =
    key.removeSuffix("Action")
        .replace('_', ' ')
        .replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .replaceFirstChar { it.titlecase() }

@Composable
private fun TermuxPropertiesDialog(context: Context, onDismiss: () -> Unit) {
    val file = File(File(context.filesDir, "home"), ".termux/termux.properties")
    var text by remember(file) {
        mutableStateOf(runCatching { if (file.isFile) file.readText() else "" }.getOrDefault(""))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("termux.properties") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                maxLines = 12,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching {
                    file.parentFile?.mkdirs()
                    file.writeText(text)
                }.onSuccess {
                    Toast.makeText(context, "Saved termux.properties", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, "Could not save: ${it.message}", Toast.LENGTH_LONG).show()
                }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MirrorDialog(context: Context, onDismiss: () -> Unit) {
    var selected by remember { mutableStateOf(currentMirror(context)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Termux package mirror") },
        text = {
            Column {
                listOf("grimler.se", "packages-cf.termux.dev").forEach { name ->
                    Row(Modifier.fillMaxWidth().clickable { selected = name }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected == name, onClick = { selected = name })
                        Text(name)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                applyMirror(context, selected)
                onDismiss()
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun currentMirror(context: Context): String {
    val chosen = File(File(context.filesDir, "usr"), "etc/termux/chosen_mirrors")
    val target = runCatching { chosen.canonicalPath }.getOrDefault("")
    return if (target.contains("packages-cf.termux.dev")) "packages-cf.termux.dev" else "grimler.se"
}

private fun applyMirror(context: Context, mirror: String) {
    Thread {
        val home = File(context.filesDir, "home")
        val prefix = File(context.filesDir, "usr")
        val script = File(prefix, "bin/nativedesk-mirror")
        val log = File(home, ".nativedesk/logs/nativedesk-mirror.log")
        runCatching {
            log.parentFile?.mkdirs()
            val process = ProcessBuilder(script.absolutePath, mirror, "--no-update", "--quiet")
                .redirectErrorStream(true)
                .apply {
                    environment()["HOME"] = home.absolutePath
                    environment()["PREFIX"] = prefix.absolutePath
                    environment()["PATH"] = File(prefix, "bin").absolutePath
                }
                .start()
            process.inputStream.bufferedReader().use { reader ->
                log.appendText("${reader.readText()}\n")
            }
            process.waitFor()
        }
    }.start()
}

private fun formatTimeout(timeoutMs: Long): String =
    if (timeoutMs < 60_000) "${timeoutMs / 1_000} sec" else "${timeoutMs / 60_000} min"

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Spacer(Modifier.height(16.dp))
    Text(title, Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = scheme.primary)
    Spacer(Modifier.height(8.dp))
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = scheme.surfaceVariant) {
        Column(Modifier.padding(vertical = 8.dp), content = content)
    }
}

@Composable
private fun SwitchRow(title: String, summary: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
            if (!summary.isNullOrEmpty()) Text(summary, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = if (enabled) onChange else null, enabled = enabled)
    }
}

@Composable
private fun ChoiceRow(title: String, entries: Array<String>, values: Array<String>, selected: String, onSelect: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = entries.indices.firstOrNull { values.getOrNull(it) == selected }?.let { entries[it] } ?: selected
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
                Text(selectedLabel, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, tint = scheme.onSurfaceVariant)
        }
        if (expanded) {
            entries.indices.forEach { index ->
                val value = values.getOrNull(index) ?: entries[index]
                Row(
                    Modifier.fillMaxWidth().clickable { onSelect(value); expanded = false }.padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = value == selected, onClick = { onSelect(value); expanded = false })
                    Text(entries[index], style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun SliderRow(title: String, value: Int, min: Int, max: Int, step: Int = 1, onFinished: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var sliderValue by remember { mutableIntStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
            Text("$sliderValue%", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        Slider(
            value = sliderValue.toFloat(),
            onValueChange = { sliderValue = it.roundToInt().coerceIn(min, max) },
            onValueChangeFinished = { onFinished(sliderValue) },
            valueRange = min.toFloat()..max.toFloat(),
            steps = if (step > 1) ((max - min) / step - 1).coerceAtLeast(0) else 0,
        )
    }
}

@Composable
private fun TextPrefRow(title: String, initialValue: String, singleLine: Boolean, onApply: (String) -> Boolean) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = text, onValueChange = { text = it }, Modifier.fillMaxWidth(), singleLine = singleLine, maxLines = if (singleLine) 1 else 6)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { if (onApply(text)) text = text.trim() }) { Text("Apply") }
        }
    }
}

@Composable
private fun ActionRow(title: String, summary: String?, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
            if (!summary.isNullOrEmpty()) Text(summary, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Text("Open", style = MaterialTheme.typography.labelLarge, color = scheme.primary, textAlign = TextAlign.End)
    }
}
