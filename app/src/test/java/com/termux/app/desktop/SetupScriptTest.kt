package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SetupScriptTest {
    private val script: String = listOf(
        File("src/main/assets/nativedesk/setup-termux-desktop-nativedesk"),
        File("app/src/main/assets/nativedesk/setup-termux-desktop-nativedesk"),
    ).first { it.isFile }.readText()

    @Test
    fun packageListOnlyUsesPackagesThatExistInTermuxRepositories() {
        assertTrue(script.contains("xkeyboard-config"))
        assertFalse(script.contains("termux-x11-nightly"))
        assertFalse(Regex("\\bxorg-xset\\b").containsMatchIn(script))
    }

    @Test
    fun audioAndKeyringPackagesAreInstalled() {
        assertTrue(script.contains("pulseaudio"))
        assertTrue(script.contains("dbus"))
        assertTrue(script.contains("gnome-keyring"))
    }

    @Test
    fun xfceNotifydIsVerifiedAtItsLibexecPath() {
        assertTrue(script.contains("lib/xfce4/notifyd/xfce4-notifyd"))
        assertFalse(script.contains("xfdesktop xfsettingsd xfce4-notifyd;"))
    }

    @Test
    fun zedAndYapfastAreMandatory() {
        assertTrue(script.contains("zed desktop-file-utils proot-distro"))
        assertTrue(script.contains("install_zed_menu_entry"))
        assertTrue(script.contains("install_yapfast"))
        assertTrue(script.contains("Exec=\$PREFIX/bin/zed"))
        assertTrue(script.contains("Exec=\$PREFIX/bin/yapfast"))
    }

    @Test
    fun settingsAndYapfastEntriesUseAbsoluteExecPaths() {
        assertTrue(script.contains("Exec=/data/data/com.termux/files/usr/bin/nativedesk-settings"))
        assertTrue(script.contains("TryExec=/data/data/com.termux/files/usr/bin/nativedesk-settings"))
        assertTrue(script.contains("TryExec=\$PREFIX/bin/yapfast"))
    }

    @Test
    fun yapfastRunsInsideProotButKeepsTheNativeX11Socket() {
        assertTrue(script.contains("proot-distro login debian --shared-x11 --shared-tmp"))
        assertTrue(script.contains("/usr/local/bin/yapfast"))
        assertTrue(script.contains("PULSE_SERVER=tcp:127.0.0.1:4712"))
    }
}
