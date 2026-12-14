package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SetupProvisioningPolicyTest {
    private val source: String = listOf(
        File("src/main/java/com/termux/app/NativeDeskProvisioner.java"),
        File("app/src/main/java/com/termux/app/NativeDeskProvisioner.java"),
    ).first { it.isFile }.readText()

    @Test
    fun setupScriptsAreReplacedAtomically() {
        assertTrue(source.contains("copyAssetAtomic(appContext, ASSET_DIRECTORY + \"/setup-termux-desktop-nativedesk\""))
        assertFalse(source.contains("copyAsset(appContext, ASSET_DIRECTORY + \"/setup-termux-desktop-nativedesk\""))
        assertTrue(source.contains("writeFileAtomic(packages"))
    }

    @Test
    fun preparationIsSerializedWithTheInstallLock() {
        assertTrue(source.contains("new InstallLock(paths.getInstallLockFile()).tryAcquire()"))
        assertTrue(source.contains("Setup is already running"))
    }

    @Test
    fun scriptsAreSyntaxCheckedBeforeTheServiceStarts() {
        assertTrue(source.contains("SetupScriptCheck.INSTANCE.validate"))
        assertTrue(source.contains("Setup script is invalid"))
    }
}
