package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Static contract checks for the single-session desktop and setup flow. */
class DesktopContractTest {
    private fun source(vararg names: String): String =
        names.map(::File).first { it.isFile }.readText()

    @Test
    fun successfulStartDoesNotStopTheServerOnASecondaryProbe() {
        val text = source(
            "src/main/java/com/termux/app/desktop/DesktopSession.kt",
            "app/src/main/java/com/termux/app/desktop/DesktopSession.kt",
        )
        val start = text.substringAfter("private suspend fun startLocked")
            .substringBefore("private suspend fun publishRunning")
        assertFalse(start.contains("run(\"stop\""))
        assertTrue(start.contains("leaving the server running"))
    }

    @Test
    fun onlyFailedRepairsAutomatically() {
        val text = source(
            "src/main/java/com/termux/app/desktop/DesktopSupervisor.kt",
            "app/src/main/java/com/termux/app/desktop/DesktopSupervisor.kt",
        )
        assertTrue(text.contains("fun shouldAutoRepair(status: HealthStatus): Boolean = status == HealthStatus.FAILED"))
    }

    @Test
    fun stateWritesUseAUniqueTemporaryFile() {
        val text = source(
            "src/main/java/com/termux/app/desktop/InstallState.kt",
            "app/src/main/java/com/termux/app/desktop/InstallState.kt",
        )
        assertTrue(text.contains("File.createTempFile"))
        assertFalse(text.contains("\"state.json.tmp\""))
    }

    @Test
    fun everyDesktopUsesTheOfficialSessionUnderDbusLaunch() {
        val script = source(
            "src/main/assets/nativedesk/nd-session",
            "app/src/main/assets/nativedesk/nd-session",
        )
        assertTrue(script.contains("setsid dbus-launch --exit-with-session \"\$THEME_WRAPPER\" \"\$SESSION_CMD\""))
        assertTrue(script.contains("nativedesk-apply-theme"))
        assertTrue(script.contains("nativedesk-session-wrapper.sh"))
        for (session in listOf(
            "xfce4-session", "lxqt-session", "mate-session", "cinnamon-session",
            "startplasma-x11", "gnome-session", "i3", "awesome", "bspwm", "dwm",
            "fluxbox", "icewm", "wmaker",
        )) {
            assertTrue("missing $session mapping", script.contains(session))
        }
        assertTrue(script.contains("XDG_RUNTIME_DIR"))
        assertTrue(script.contains("XDG_SESSION_TYPE=x11"))
        assertTrue(script.contains("start_audio"))
        assertTrue(script.contains("pulseaudio --start --exit-idle-time=-1"))
        assertTrue(script.contains("render.env"))
        assertTrue(script.contains("pactl info"))
        assertTrue(script.contains("start_system_dbus"))
        assertFalse(script.contains("PULSE_SERVER=\"unix:\$RUNTIME/pulse/native\""))
        assertTrue(script.contains("GALLIUM_DRIVER=zink"))
        assertTrue(script.contains("VK_ICD_FILENAMES"))
        assertTrue(script.contains("GALLIUM_DRIVER=virpipe"))
        assertTrue(script.contains("GALLIUM_DRIVER=llvmpipe"))
        assertTrue(script.contains("NATIVEDESK_GPU_BACKEND"))
    }

    @Test
    fun setupInstallsTheFullDesktopAndVerifiesItsProcesses() {
        val script = source(
            "src/main/assets/nativedesk/setup-termux-desktop-nativedesk",
            "app/src/main/assets/nativedesk/setup-termux-desktop-nativedesk",
        )
        for (packageName in listOf(
            "xfce4-session", "xfwm4", "xfce4-panel", "xfdesktop", "xfsettingsd",
            "xfce4-notifyd", "pulseaudio", "procps", "mesa-demos",
        )) {
            assertTrue("missing package $packageName", script.contains(packageName))
        }
        assertTrue(script.contains("verify_de_commands"))
        assertTrue("setup must require 5 GiB", script.contains("5242880"))
        assertTrue(script.contains("at least 5 GB free storage"))
        assertFalse("the removed companion package must not be installed", script.contains("polkit-gnome"))
        for (removed in listOf("pulseaudio-utils", "mesa-utils", "polkit-kde-agent", "lxqt-settings")) {
            assertFalse("$removed is not available in the Termux repositories", script.contains(removed))
        }
    }

    @Test
    fun provisionerStagesTheSecretCliForTheSetupScript() {
        val provisioner = source(
            "src/main/java/com/termux/app/NativeDeskProvisioner.java",
            "app/src/main/java/com/termux/app/NativeDeskProvisioner.java",
        )
        for (name in listOf("nd-session", "nativedesk-health.sh", "nativedesk-apply-theme", "nativedesk-secret", "yapfast.svg")) {
            assertTrue(
                "$name must be copied to both prefix/bin and ~/.nativedesk",
                provisioner.contains("\"$name\""),
            )
        }
    }

    @Test
    fun desktopGateRequiresStateAndTheInstallCompleteMarker() {
        val gate = source(
            "src/main/java/com/termux/app/desktop/InstallGate.kt",
            "app/src/main/java/com/termux/app/desktop/InstallGate.kt",
        )
        assertTrue(gate.contains("state.isComplete && marker.isFile"))
        val service = source(
            "src/main/java/com/termux/app/DesktopSessionService.kt",
            "app/src/main/java/com/termux/app/DesktopSessionService.kt",
        )
        assertTrue(service.contains("val canStart = allowStart && gateOpen()"))
        assertTrue(service.contains("private fun gateOpen(): Boolean = InstallGate.isOpen"))
        val engine = source(
            "src/main/java/com/termux/app/desktop/SetupEngine.kt",
            "app/src/main/java/com/termux/app/desktop/SetupEngine.kt",
        )
        assertTrue(engine.contains("paths.installComplete.writeText"))
        assertTrue(engine.contains("paths.installComplete.delete()"))
        assertTrue(engine.contains("installShellStartup(request)"))
    }

    @Test
    fun keyboardTogglesBroadcastTheRequestedActionWithoutLooping() {
        val text = source(
            "../lorie/src/main/java/com/termux/x11/input/TouchInputHandler.java",
            "lorie/src/main/java/com/termux/x11/input/TouchInputHandler.java",
        )
        val action = text.substringAfter("public BiConsumer<Integer, Boolean> extractUserActionFromPreferences")
            .substringBefore("public static PendingIntent extractIntentFromPreferences")
        assertTrue(action.contains("case \"toggle soft keyboard\":"))
        assertTrue(action.contains("case \"toggle additional key bar\":"))
        assertTrue(action.contains("new Intent(MainActivity.ACTION_CUSTOM)"))
        assertTrue(action.contains("intent.putExtra(\"what\", name)"))
        assertTrue(action.contains("EXTRA_RESOLVED_ACTION, pref.asList().get()"))
        assertTrue(action.contains("CmdEntryPoint.EXTRA_DOCUMENT_TAG, mActivity.getTag()"))
        assertTrue(action.contains("intent.setPackage(mActivity.getPackageName())"))
        assertTrue(action.contains("mActivity.sendBroadcast(intent)"))
        assertTrue(text.contains("List<String>") || text.contains("EXTRA_RESOLVED_ACTION"))

        val app = source(
            "../lorie/src/main/java/com/termux/x11/LorieApp.java",
            "lorie/src/main/java/com/termux/x11/LorieApp.java",
        )
        val receive = app.substringAfter("case MainActivity.ACTION_CUSTOM:")
            .substringBefore("break;")
        assertTrue(receive.contains("intent.getStringExtra(TouchInputHandler.EXTRA_RESOLVED_ACTION)"))
        assertTrue(receive.contains("executeResolvedAction(resolved)"))
        assertTrue("the unresolved fallback must not re-broadcast a resolved toggle",
            receive.indexOf("executeResolvedAction") < receive.indexOf("extractUserActionFromPreferences"))
        assertTrue(text.contains("public boolean handleBackButton()"))
        assertTrue(text.contains("backButtonAction.accept(KEYCODE_BACK, true)"))
    }

    @Test
    fun systemImeStaysEnabledForTheDisplaySurface() {
        val view = source(
            "../lorie/src/main/java/com/termux/x11/LorieView.java",
            "lorie/src/main/java/com/termux/x11/LorieView.java",
        )
        assertTrue(view.contains("onCheckIsTextEditor()"))
        assertTrue(view.contains("return mConnection;"))
        assertTrue(view.contains("InputType.TYPE_CLASS_TEXT"))
        assertTrue(view.contains("mIMM.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)"))
        assertFalse(view.contains("outAttrs.inputType = InputType.TYPE_NULL"))

        val activity = source(
            "../lorie/src/main/java/com/termux/x11/MainActivity.java",
            "lorie/src/main/java/com/termux/x11/MainActivity.java",
        )
        assertTrue(activity.contains("registerOnBackInvokedCallback"))
        assertTrue(activity.contains("public void toggleKeyboardVisibility()"))
        assertTrue(activity.contains("prefs.enforceCharBasedInput.put(false)"))
        assertTrue(activity.contains("prefs.showIMEWhileExternalConnected.put(true)"))
        assertTrue(activity.contains("putInt(\"capturedPointerSpeedFactor\", 120)"))
        assertTrue(view.contains("EditorInfo.IME_FLAG_NO_EXTRACT_UI"))
        assertTrue(view.contains("outAttrs.initialSelStart = 0"))
        assertTrue(view.contains("keyboardRequested"))
    }

    @Test
    fun notificationExitStopsTheDesktopAndTheWholeProcess() {
        val service = source(
            "src/main/java/com/termux/app/TermuxService.java",
            "app/src/main/java/com/termux/app/TermuxService.java",
        )
        val stop = service.substringAfter("private void actionStopService()")
            .substringBefore("private void stopDesktopAndDisplay()")
        assertTrue(stop.contains("stopDesktopAndDisplay()"))
        assertTrue(stop.contains("killProcess"))
        val helper = service.substringAfter("private void stopDesktopAndDisplay()")
            .substringBefore("\n    /** Kill all TermuxSessions")
        assertTrue(helper.contains("DesktopSessionService.ACTION_STOP"))
        assertTrue(helper.contains("com.termux.x11.ACTION_STOP"))
    }

    @Test
    fun nativeDeskSettingsHasARealTermuxInterpreterShebang() {
        val settings = source(
            "src/main/assets/nativedesk/nativedesk-settings.py",
            "app/src/main/assets/nativedesk/nativedesk-settings.py",
        )
        assertTrue(settings.startsWith("#!/data/data/com.termux/files/usr/bin/python3\n"))
        assertFalse(settings.startsWith("#!/usr/bin/env"))
    }

    @Test
    fun tx11startStartsAudioSessionAndDisplayWithoutASecondTask() {
        val launcher = source(
            "src/main/assets/nativedesk/tx11start",
            "app/src/main/assets/nativedesk/tx11start",
        )
        assertTrue(launcher.contains("nd-session start"))
        assertTrue(launcher.contains("NATIVEDESK_FORCE_SOFTWARE"))
        assertTrue(launcher.contains("NATIVEDESK_LEGACY"))
        assertTrue(launcher.contains("am start --user 0 -n com.termux/com.termux.x11.MainActivity"))
        assertFalse(launcher.contains("termux-x11 :0"))
    }

    @Test
    fun fallbackPageUsesTheSetupVisualLanguage() {
        val layout = source(
            "../lorie/src/main/res/layout/main_activity.xml",
            "lorie/src/main/res/layout/main_activity.xml",
        )
        assertTrue(layout.contains("@color/nd_bg"))
        assertTrue(layout.contains("@drawable/nd_fallback_primary"))
        assertTrue(layout.contains("@font/nd_poppins_medium"))
        for (id in listOf("stub", "lorieView", "textView", "start_desktop_button",
            "preferences_button", "help_button", "exit_button", "mouse_buttons")) {
            assertTrue("missing $id", layout.contains("@+id/$id"))
        }
    }

    @Test
    fun termuxSettingsUseTheNativeDeskThemeAndCardLayouts() {
        val manifest = source("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("Theme.TermuxApp.NativeDeskSettings"))
        val styles = source("src/main/res/values/styles.xml", "app/src/main/res/values/styles.xml")
        assertTrue(styles.contains("preferenceStyle\">@style/Preference.NativeDesk"))
        assertTrue(styles.contains("@layout/nd_preference_material"))
        assertTrue(styles.contains("@color/nd_bg"))
        val root = source("src/main/res/xml/root_preferences.xml", "app/src/main/res/xml/root_preferences.xml")
        assertTrue(root.contains("@layout/nd_settings_header"))
        assertTrue(root.contains("<PreferenceCategory"))
    }

    @Test
    fun desktopScriptsNoLongerDependOnPolkitGnome() {
        for (name in listOf(
            "src/main/assets/nativedesk/nd-session",
            "src/main/assets/nativedesk/nativedesk-health.sh",
            "src/main/assets/nativedesk/setup-termux-desktop-nativedesk",
        )) {
            val text = source(name, "app/$name")
            assertFalse("$name still references polkit-gnome", text.contains("polkit-gnome"))
        }
        val health = source("src/main/assets/nativedesk/nativedesk-health.sh", "app/src/main/assets/nativedesk/nativedesk-health.sh")
        assertTrue(health.contains("[x]fdesktop"))
        val session = source("src/main/assets/nativedesk/nd-session", "app/src/main/assets/nativedesk/nd-session")
        assertTrue(session.contains("[x]fdesktop"))
    }

    @Test
    fun desktopHealthKeepsOptionalXfceComponentsInformational() {
        val text = source(
            "src/main/java/com/termux/app/desktop/DesktopSupervisor.kt",
            "app/src/main/java/com/termux/app/desktop/DesktopSupervisor.kt",
        )
        assertTrue(text.contains("val coreComponents = listOf(\"xfce4-session\", \"xfwm4\", \"xfce4-panel\")"))
        assertTrue(text.contains("val optionalComponents = listOf(\"xfdesktop\", \"polkit-gnome-authentication-agent-1\", \"thunar\")"))
        assertTrue(text.contains("HealthStatus.FAILED"))
        assertTrue(text.contains("healthFailureTimes.size >= 3"))
        assertTrue(text.contains("Automatic repair is paused."))
    }

    @Test
    fun settingsCommandIsInstalledInPrefixBin() {
        val provisioner = source(
            "src/main/java/com/termux/app/NativeDeskProvisioner.java",
            "app/src/main/java/com/termux/app/NativeDeskProvisioner.java",
        )
        assertTrue(provisioner.contains("new File(prefixBin, \"nativedesk-settings\")"))
        assertTrue(provisioner.contains("nativedesk-settings.py"))

        val setup = source(
            "src/main/assets/nativedesk/setup-termux-desktop-nativedesk",
            "app/src/main/assets/nativedesk/setup-termux-desktop-nativedesk",
        )
        assertTrue(setup.contains("source \"\$HOME/.nativedesk/app.env\""))
        assertTrue(setup.contains("cp \"\$src\" \"\$PREFIX/libexec/nativedesk/nativedesk-settings.py\""))
        assertTrue(setup.contains("chmod 644 \"\$PREFIX/libexec/nativedesk/nativedesk-settings.py\""))
        assertTrue(setup.contains("cat >\"\$PREFIX/bin/nativedesk-settings\" <<'NATIVEDESK_SETTINGS_WRAPPER'"))
        assertTrue(setup.contains("#!/data/data/com.termux/files/usr/bin/bash"))
        assertTrue(setup.contains("\"\$PREFIX/bin/python3\" \"\$PREFIX/libexec/nativedesk/nativedesk-settings.py\" \"\$@\""))
        assertTrue(setup.contains("chmod 755 \"\$PREFIX/bin/nativedesk-settings\""))
        assertTrue(setup.contains("command -v nativedesk-settings"))
        assertTrue(setup.contains("python pygobject gtk3 libsecret"))
        assertTrue(setup.contains("command -v python3"))
        assertTrue(setup.contains("import gi; gi.require_version('Gtk','3.0')"))
        assertTrue(setup.contains("GTK/PyGObject Python bindings are missing"))
        assertTrue(setup.contains("Exec=/data/data/com.termux/files/usr/bin/nativedesk-settings"))

        val wrapper = source(
            "src/main/assets/nativedesk/nativedesk-settings-wrapper",
            "app/src/main/assets/nativedesk/nativedesk-settings-wrapper",
        )
        assertTrue(wrapper.startsWith("#!/data/data/com.termux/files/usr/bin/bash\n"))
        assertTrue(wrapper.contains(". \"\$HOME/.nativedesk/app.env\""))
        assertTrue(wrapper.contains("export DISPLAY=\"\${DISPLAY:-:0}\""))
        assertTrue(wrapper.contains("\$PREFIX/libexec/nativedesk/nativedesk-settings.py"))
        assertTrue(wrapper.contains(">>\"\$log\" 2>&1"))

        val settingsApp = source(
            "src/main/assets/nativedesk/nativedesk-settings.py",
            "app/src/main/assets/nativedesk/nativedesk-settings.py",
        )
        assertTrue(settingsApp.contains("usage: nativedesk-settings [--help]"))
        for (path in listOf(
            "src/main/assets/nativedesk/nativedesk-settings.py",
            "../provisioning/nativedesk-settings.py",
        )) {
            val file = File(path).takeIf(File::isFile) ?: File("app/$path")
            assertTrue("$path is missing", file.isFile)
            val head = String(file.readBytes().take(60).toByteArray(), Charsets.US_ASCII)
            assertTrue("$path must start with the Termux python3 shebang", head.startsWith("#!/data/data/com.termux/files/usr/bin/python3\n"))
            assertFalse("$path must not contain CRLF", head.contains("\r"))
            assertFalse("$path must not contain a BOM", head.startsWith("\uFEFF"))
        }
    }

    @Test
    fun bundledX11LoaderHasNoStandalonePackageLookup() {
        val loader = File("src/main/assets/nativedesk/termux-x11-loader").takeIf(File::isFile)
            ?: File("app/src/main/assets/nativedesk/termux-x11-loader")
        assertTrue("bundled termux-x11 loader is missing", loader.isFile)
        val bytes = String(loader.readBytes(), Charsets.ISO_8859_1)
        assertTrue("loader must honor NATIVEDESK_APK_PATH", bytes.contains("NATIVEDESK_APK_PATH"))
        assertFalse("loader must not target the standalone package", bytes.contains("com.termux.x11"))

        val provisioner = source(
            "src/main/java/com/termux/app/NativeDeskProvisioner.java",
            "app/src/main/java/com/termux/app/NativeDeskProvisioner.java",
        )
        assertTrue(provisioner.contains("ensureX11Loader"))
        assertTrue(provisioner.contains("termux-x11-loader"))
        assertTrue(provisioner.contains("Os.chmod"))
        assertTrue(provisioner.contains("0700"))

        val guard = source(
            "src/main/java/com/termux/app/desktop/TermuxX11Loader.kt",
            "app/src/main/java/com/termux/app/desktop/TermuxX11Loader.kt",
        )
        assertTrue(guard.contains("--loader-commit"))
        assertTrue(guard.contains("ensureX11Loader"))
        val script = source("src/main/assets/nativedesk/nd-session", "app/src/main/assets/nativedesk/nd-session")
        assertTrue(script.contains("\"\$PREFIX/bin/termux-x11\""))
    }

    @Test
    fun launcherIsSingleTaskAndNewIntentResumesTheSession() {
        val manifest = source("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        val launcher = manifest.substringAfter("android:name=\".app.NativeDeskSetupActivity\"")
            .substringBefore("</activity>")
        assertTrue(launcher.contains("android:launchMode=\"singleTask\""))
        assertTrue(launcher.contains("android:taskAffinity=\"\${TERMUX_PACKAGE_NAME}\""))
        assertFalse(launcher.contains("documentLaunchMode"))
        assertFalse(launcher.contains("LEANBACK_LAUNCHER"))

        val activity = source(
            "src/main/java/com/termux/app/NativeDeskSetup.kt",
            "app/src/main/java/com/termux/app/NativeDeskSetup.kt",
        )
        val newIntent = activity.substringAfter("override fun onNewIntent")
            .substringBefore("private fun routeInitial")
        assertFalse(newIntent.contains("finish()"))
        assertFalse(newIntent.contains("recreate()"))
        assertTrue(newIntent.contains("openDesktop()"))
    }

    @Test
    fun doNotBreakCursorTrackpadPackageIdentityOrMirror() {
        val prefs = source(
            "../lorie/src/main/res/xml/preferences.xml",
            "lorie/src/main/res/xml/preferences.xml",
        )
        assertTrue(prefs.contains("app:key=\"cursorOverlay\" app:defaultValue=\"false\""))

        val input = source(
            "../lorie/src/main/java/com/termux/x11/input/TouchInputHandler.java",
            "lorie/src/main/java/com/termux/x11/input/TouchInputHandler.java",
        )
        assertFalse(input.contains("tapToMove"))
        assertTrue(input.contains("if (!(mInputStrategy instanceof InputStrategyInterface.TrackpadInputStrategy))"))

        val manifest = source("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("\${TERMUX_PACKAGE_NAME}"))

        val mirror = source(
            "../provisioning/nativedesk-mirror",
            "provisioning/nativedesk-mirror",
        )
        assertTrue(mirror.contains("grimler.se"))
        assertTrue(mirror.contains("--yes") || mirror.contains("-y"))
    }
}
