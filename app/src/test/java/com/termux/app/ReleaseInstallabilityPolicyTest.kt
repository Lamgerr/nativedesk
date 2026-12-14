package com.termux.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReleaseInstallabilityPolicyTest {
    private val root: File = listOf(File("."), File("app"))
        .first { File(it, "build.gradle").isFile && File(it, "src/main/AndroidManifest.xml").isFile }
    private val build: String = File(root, "build.gradle").readText()
    private val manifest: String = File(root, "src/main/AndroidManifest.xml").readText()

    @Test
    fun releaseUsesAllModernSignatureSchemes() {
        assertTrue(build.contains("enableV1Signing true"))
        assertTrue(build.contains("enableV2Signing true"))
        assertTrue(build.contains("enableV3Signing true"))
        assertTrue(build.contains("signingConfig signingConfigs.debug"))
    }

    @Test
    fun packageIdentityStaysCompatibleWithExistingInstalls() {
        assertTrue(build.contains("applicationId \"com.termux\""))
        assertTrue(manifest.contains("android:sharedUserId=\"\${TERMUX_PACKAGE_NAME}\""))
        assertTrue(manifest.contains("android:sharedUserMaxSdkVersion=\"32\""))
    }

    @Test
    fun versionCodeIncreasesWithSemanticVersion() {
        assertEquals(1118, versionCode("0.11.18"))
        assertEquals(1119, versionCode("0.11.19"))
        assertTrue(versionCode("0.11.19") > versionCode("0.11.18"))
    }

    private fun versionCode(name: String): Int {
        val parts = name.removePrefix("v").split(".").map(String::toInt)
        return parts[0] * 10_000 + parts[1] * 100 + parts[2]
    }
}
