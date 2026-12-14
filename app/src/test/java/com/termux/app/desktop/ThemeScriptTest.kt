package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ThemeScriptTest {
    private val script: String = listOf(
        File("src/main/assets/nativedesk/nativedesk-apply-theme"),
        File("app/src/main/assets/nativedesk/nativedesk-apply-theme"),
    ).first { it.isFile }.readText()

    @Test
    fun everyDesktopGetsTheSelectedThemeThroughItsOwnConfigKey() {
        assertTrue(script.contains("theme.env"))
        assertTrue(script.contains("xfconf_set xsettings /Net/ThemeName"))
        assertTrue(script.contains("xfconf_set xsettings /Net/IconThemeName"))
        assertTrue(script.contains("xfconf_set xfwm4 /general/theme"))
        assertTrue(script.contains("org.mate.interface gtk-theme"))
        assertTrue(script.contains("org.gnome.desktop.interface gtk-theme"))
        assertTrue(script.contains("org.gnome.desktop.wm.preferences theme"))
        assertTrue(script.contains("lxqt.conf"))
        assertTrue(script.contains("lookandfeeltool"))
        assertTrue(script.contains("openbox/rc.xml"))
    }

    @Test
    fun themingRequiresTheLiveDbusSessionAndNeverFailsTheSession() {
        assertTrue(script.contains("DBUS_SESSION_BUS_ADDRESS"))
        assertTrue(script.contains("set +e"))
        assertTrue(script.contains("|| true"))
        assertTrue(script.trimEnd().endsWith("exit 0"))
        assertFalse(script.contains("exec "))
    }
}
