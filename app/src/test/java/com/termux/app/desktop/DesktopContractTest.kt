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
            "xfce4-notifyd", "polkit-gnome", "pulseaudio-utils", "procps", "polkit",
        )) {
            assertTrue("missing package $packageName", script.contains(packageName))
        }
        assertTrue(script.contains("verify_de_commands"))
        assertTrue("setup must require 5 GiB", script.contains("5242880"))
        assertTrue(script.contains("at least 5 GB free storage"))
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
