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
        assertTrue(script.contains("setsid dbus-launch --exit-with-session \"\$SESSION_CMD\""))
        for (session in listOf(
            "xfce4-session", "lxqt-session", "mate-session", "cinnamon-session",
            "startplasma-x11", "gnome-session", "i3", "awesome", "bspwm", "dwm",
            "fluxbox", "icewm", "wmaker",
        )) {
            assertTrue("missing $session mapping", script.contains(session))
        }
        assertTrue(script.contains("XDG_RUNTIME_DIR"))
        assertTrue(script.contains("XDG_SESSION_TYPE=x11"))
        assertTrue(script.contains("PULSE_SERVER=auto"))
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
            "xfce4-notifyd", "pulseaudio-utils", "procps", "polkit",
        )) {
            assertTrue("missing package $packageName", script.contains(packageName))
        }
        assertTrue(script.contains("verify_de_commands"))
        assertTrue("setup must require 5 GiB", script.contains("5242880"))
        assertTrue(script.contains("at least 5 GB free storage"))
        assertFalse("the removed companion package must not be installed", script.contains("polkit-gnome"))
    }

    @Test
    fun backAndSwipePreferencesBroadcastTheKeyboardToggle() {
        val text = source(
            "../lorie/src/main/java/com/termux/x11/input/TouchInputHandler.java",
            "lorie/src/main/java/com/termux/x11/input/TouchInputHandler.java",
        )
        val action = text.substringAfter("public BiConsumer<Integer, Boolean> extractUserActionFromPreferences")
            .substringBefore("public static PendingIntent extractIntentFromPreferences")
        assertTrue(action.contains("case \"toggle soft keyboard\":"))
        assertTrue(action.contains("case \"toggle additional key bar\":"))
        assertTrue(action.contains("mActivity.sendBroadcast(new Intent(MainActivity.ACTION_CUSTOM)"))
        assertTrue(action.contains("putExtra(CmdEntryPoint.EXTRA_DOCUMENT_TAG, mActivity.getTag())"))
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
        assertTrue(setup.contains("cp \"\$src\" \"\$PREFIX/bin/nativedesk-settings\""))
        assertTrue(setup.contains("chmod +x \"\$PREFIX/bin/nativedesk-settings\""))
        assertTrue(setup.contains("command -v nativedesk-settings"))

        val settingsApp = source(
            "src/main/assets/nativedesk/nativedesk-settings.py",
            "app/src/main/assets/nativedesk/nativedesk-settings.py",
        )
        assertTrue(settingsApp.contains("usage: nativedesk-settings [--help]"))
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
