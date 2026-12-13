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
}
