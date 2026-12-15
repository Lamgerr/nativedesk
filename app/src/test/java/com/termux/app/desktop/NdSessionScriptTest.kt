package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NdSessionScriptTest {
    private val script: String = listOf(
        File("src/main/assets/nativedesk/nd-session"),
        File("app/src/main/assets/nativedesk/nd-session"),
    ).first { it.isFile }.readText()

    @Test
    fun oneScriptOwnsTheProcessGroup() {
        assertTrue(script.contains("setsid"))
        assertTrue(script.contains("kill -TERM -\"\$g\""))
        assertTrue(script.contains("PGIDFILE"))
        assertFalse(script.contains("CmdEntryPoint"))
        assertTrue(script.contains("\"\$PREFIX/bin/termux-x11\""))
    }

    @Test
    fun staleSocketAndLockAreRemovedBeforeStarting() {
        assertTrue(script.contains("rm -f \"\$SOCKET\""))
        assertTrue(script.contains(".X0-lock"))
        assertTrue(script.contains("/tmp/.X11-unix/X0"))
    }

    @Test
    fun answeringXServerRepairsAStalePidfileInsteadOfStartingASecondServer() {
        assertTrue(script.contains("x_discover_pid"))
        assertTrue(script.contains("x_repair_pidfile"))
        assertTrue(script.contains("if x_answering; then"))
        assertTrue(script.contains("reusing it"))
    }

    @Test
    fun audioKeyringAndSystemDbusStartBeforeTheSession() {
        assertTrue(script.contains("post-frame"))
        assertTrue(script.contains("pulseaudio --start --exit-idle-time=-1"))
        assertTrue(script.contains("render.env"))
        assertTrue(script.contains("pactl info"))
        assertTrue(script.contains("start_system_dbus"))
        assertTrue(script.contains("gnome-keyring-daemon"))
        val start = script.substringAfter("start)\n    reason=")
        assertTrue(start.indexOf("start_audio") < start.indexOf("start_x \"\$reason\""))
        assertTrue(start.indexOf("start_system_dbus") < start.indexOf("start_x \"\$reason\""))
    }

    @Test
    fun themeApplierRunsInsideTheDbusSessionBeforeTheDesktop() {
        assertTrue(script.contains("nativedesk-session-wrapper.sh"))
        assertTrue(script.contains("nativedesk-apply-theme"))
        assertTrue(script.contains("dbus-launch --exit-with-session \"\$THEME_WRAPPER\" \"\$SESSION_CMD\""))
        assertTrue(script.contains("exec \"\$@\""))
    }

    @Test
    fun refusesToStartBeforeTheInstallCompleteMarkerExists() {
        assertTrue(script.contains("install-complete"))
        assertTrue(script.contains("setup incomplete; refusing to start"))
        assertTrue(script.contains("--post-setup"))
    }

    @Test
    fun plasmaDoesNotRequireTheUnavailablePolkitAgent() {
        assertFalse(script.contains("polkit-kde-authentication-agent-1"))
    }

    @Test
    fun cinnamonOptionalProcessesMatchTheInstalledBinaries() {
        assertTrue(script.contains("[c]sd-xsettings"))
        assertFalse(script.contains("[c]innamon-settings-daemon"))
        assertFalse(script.contains("[c]innamon-notification-daemon"))
    }

    @Test
    fun verifyPollsCoreComponentsAndTreatsNotifydAsOptional() {
        assertTrue(script.contains("NATIVEDESK_SESSION_SETTLE_SECONDS:-8"))
        assertTrue(script.contains("sleep 0.5"))
        assertTrue(script.contains("desktop_optional"))
        assertTrue(script.contains("[x]fce4-notifyd"))
        assertFalse(script.contains("settle=\"\${NATIVEDESK_SESSION_SETTLE_SECONDS:-30}\" }"))
        assertTrue(script.contains("software-rendering.recommended"))
        assertTrue(script.contains("glxinfo did not report a renderer; continuing"))
    }

    @Test
    fun stopDoesNotKillTheUsersFileManager() {
        val stop = script.substringAfter("stop() {").substringBefore("\n}")
        assertFalse(stop.contains("[t]hunar"))
        assertFalse(stop.contains("[n]emo"))
        assertFalse(stop.contains("[c]aja"))
    }

    @Test
    fun localBinWinsOverThePrefix() {
        assertTrue(script.contains("export PATH=\"\$HOME/.local/bin:\$PREFIX/bin:\$PATH\""))
    }

    @Test
    fun oldMultiInstanceLaunchersAreGone() {
        assertFalse(script.contains("\$PREFIX/bin/tx11start"))
        assertFalse(script.contains("nativedesk-session \"$@\""))
        assertFalse(script.contains("NATIVEDESK_SESSION_ONLY"))
        assertFalse(script.contains("NATIVEDESK_X_ONLY"))
    }
}
