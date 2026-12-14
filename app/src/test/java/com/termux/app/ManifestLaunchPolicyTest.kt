package com.termux.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ManifestLaunchPolicyTest {
    private fun source(path: String): String {
        val candidates = listOf(File(path), File("../$path"))
        return candidates.first { it.isFile }.readText()
    }

    @Test
    fun launcherIsSingleTaskInThePackageTask() {
        val manifest = source("app/src/main/AndroidManifest.xml")
        val launcher = Regex("<activity\\b[^>]*?>.*?</activity>", RegexOption.DOT_MATCHES_ALL)
            .findAll(manifest)
            .map { it.value }
            .firstOrNull { it.contains("LAUNCHER") }
            .orEmpty()
        assertTrue(launcher.isNotEmpty())
        assertTrue(launcher.contains("android:launchMode=\"singleTask\""))
        assertTrue(launcher.contains("android:taskAffinity=\"\${TERMUX_PACKAGE_NAME}\""))
        assertFalse(launcher.contains("documentLaunchMode"))
    }

    @Test
    fun everyDeclaredLaunchModeIsSingleTask() {
        val manifests = source("app/src/main/AndroidManifest.xml") +
            source("lorie/src/main/AndroidManifest.xml")
        val modes = Regex("android:launchMode=\"([^\"]+)\"")
            .findAll(manifests)
            .map { it.groupValues[1] }
            .toList()
        assertTrue("no launchMode was found", modes.isNotEmpty())
        assertTrue("launchMode must be singleTask: $modes", modes.all { it == "singleTask" })
    }

    @Test
    fun noSecondDesktopTaskOrProcessIsDeclared() {
        val manifests = source("app/src/main/AndroidManifest.xml") +
            source("lorie/src/main/AndroidManifest.xml")
        assertFalse(manifests.contains("android:documentLaunchMode"))
        assertFalse(manifests.contains("android:process"))
        assertFalse(manifests.contains("android:excludeFromRecents=\"false\""))
    }

    @Test
    fun noCodeCreatesDocumentOrMultipleTasks() {
        val roots = listOf(File("app/src/main/java"), File("../app/src/main/java"),
            File("lorie/src/main/java"), File("../lorie/src/main/java"))
        val offenders = roots.filter { it.isDirectory }.flatMap { it.walkTopDown() }
            .filter { it.isFile && (it.extension == "java" || it.extension == "kt") }
            .filter { file ->
                val text = file.readText()
                text.contains("FLAG_ACTIVITY_NEW_DOCUMENT") || text.contains("FLAG_ACTIVITY_MULTIPLE_TASK")
            }
            .toList()
        assertTrue("document/multiple-task launches: $offenders", offenders.isEmpty())
    }
}
