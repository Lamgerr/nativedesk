package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Fails the build when a second task or document can be created. */
class LaunchConfigTest {
    private val root: File = listOf(File("."), File("app")).first { File(it, "src/main/AndroidManifest.xml").isFile }
    private val manifest: String = File(root, "src/main/AndroidManifest.xml").readText()
    private val manifests: List<String> = listOf(
        File(root, "src/main/AndroidManifest.xml"),
        File("lorie/src/main/AndroidManifest.xml"),
    ).filter { it.isFile }.map { it.readText() }

    @Test
    fun everyDeclaredLaunchModeIsSingleTask() {
        manifests.forEach { text ->
            Regex("android:launchMode=\"([^\"]+)\"").findAll(text).forEach {
                assertEquals("launchMode must stay singleTask", "singleTask", it.groupValues[1])
            }
        }
    }

    @Test
    fun documentAndMultipleTaskModesAreForbidden() {
        manifests.forEach { assertFalse(it.contains("documentLaunchMode")) }
        val sources = listOf(File(root, "src/main"), File("lorie/src/main")).flatMap { it.walkTopDown().toList() }
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
        sources.forEach { file ->
            val text = file.readText()
            assertFalse("${file.name} uses NEW_DOCUMENT", text.contains("FLAG_ACTIVITY_NEW_DOCUMENT"))
            assertFalse("${file.name} uses MULTIPLE_TASK", text.contains("FLAG_ACTIVITY_MULTIPLE_TASK"))
        }
    }

    @Test
    fun bootAndPackageUpdateReceiversNeverOpenAnActivity() {
        val bootFiles = listOf(
            File(root, "src/main/java/com/termux/app/NativeDeskBoot.kt"),
            File(root, "src/main/java/com/termux/app/event/SystemEventReceiver.java"),
        ).filter { it.isFile }
        assertTrue("boot routing sources are missing", bootFiles.size == 2)
        bootFiles.forEach { file ->
            val text = file.readText()
            assertFalse("${file.name} opens an activity at boot", text.contains("startActivity"))
            assertFalse("${file.name} opens an activity at boot", text.contains("startActivityForResult"))
        }
    }

    @Test
    fun launcherActivityUsesThePackageAffinity() {
        val launcher = manifest.substringAfter("android:name=\".app.NativeDeskSetupActivity\"")
            .substringBefore("</activity>")
        assertTrue(launcher.contains("android:launchMode=\"singleTask\""))
        assertTrue(launcher.contains("android:taskAffinity=\"${'$'}{TERMUX_PACKAGE_NAME}\""))
        assertFalse(launcher.contains("excludeFromRecents=\"true\""))
    }
}
