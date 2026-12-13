package com.termux.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Prevents the X server from ever loading another installed Termux:X11 APK. */
class DisplayIdentityPolicyTest {
    private fun source(path: String): String =
        listOf(File(path), File("../$path")).first { it.isFile }.readText()

    @Test
    fun loaderUsesTheHostAppPathsAndNeverCachesAPackagePath() {
        val loader = source("shell-loader/src/main/c/loader.cpp")
        assertTrue(loader.contains("NATIVEDESK_APK_PATH"))
        assertTrue(loader.contains("NATIVEDESK_NATIVE_LIB_DIR"))
        assertTrue(loader.contains("NATIVEDESK_CLIENT_COMMIT"))
        assertTrue(loader.contains("display-mismatch"))
        assertFalse("stale APK cache must be gone", loader.contains("termux-x11.apk"))
    }

    @Test
    fun serverAndClientCarryTheSameCommit() {
        val entry = source("lorie/src/main/java/com/termux/x11/CmdEntryPoint.java")
        val app = source("lorie/src/main/java/com/termux/x11/LorieApp.java")
        assertTrue(entry.contains("EXTRA_SERVER_COMMIT"))
        assertTrue(entry.contains("putExtra(EXTRA_SERVER_COMMIT, BuildConfig.COMMIT)"))
        assertTrue(app.contains("EXTRA_SERVER_COMMIT"))
        assertTrue(app.contains("showDisplayComponentMismatch"))
    }

    @Test
    fun mismatchIsNotReportedAsNotConnected() {
        val activity = source("lorie/src/main/java/com/termux/x11/MainActivity.java")
        assertTrue(activity.contains("readDisplayMismatch()"))
        assertTrue(activity.contains("R.string.display_component_mismatch"))
        assertTrue(source("lorie/src/main/res/values/strings.xml").contains("Display component mismatch"))
    }

    @Test
    fun processNameUsesTheHostApplicationId() {
        val loader = source("shell-loader/src/main/c/loader.cpp")
        assertFalse(loader.contains("--nice-name=termux-x11 com.termux.x11"))
        assertTrue(loader.contains("--nice-name=termux-x11 \" APPLICATION_ID"))
        val native = source("lorie/src/main/cpp/lorie/activity/activity.cpp")
        assertFalse(native.contains("strcmp(__progname, \"com.termux.x11\")"))
        assertTrue(native.contains("strcmp(__progname, APPLICATION_ID)"))
    }
}
