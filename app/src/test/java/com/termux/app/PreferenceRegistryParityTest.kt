package com.termux.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PreferenceRegistryParityTest {
    /**
     * Intentionally absent from the Compose screen:
     * - touchMode is locked to trackpad (value "1") by NativeDesk.
     */
    private val intentionallyHidden = setOf("touchMode")

    @Test
    fun everyVisibleXmlPreferenceHasARegistryEntry() {
        val xml = File("src/main/res/xml/preferences.xml").takeIf(File::isFile)
            ?: File("../lorie/src/main/res/xml/preferences.xml")
        assertTrue("preferences.xml is missing", xml.isFile)
        val keys = Regex("<(\\w+)\\b[^>]*\\bapp:key=\"([^\"]+)\"")
            .findAll(xml.readText())
            .filter { it.groupValues[1] != "PreferenceScreen" }
            .map { it.groupValues[2] }
            .toSet()
        assertTrue("no preference keys parsed", keys.isNotEmpty())
        val missing = keys.filter { it !in intentionallyHidden && it !in PreferenceRegistry.byKey }
        assertTrue("preferences.xml keys missing from PreferenceRegistry: $missing", missing.isEmpty())
    }

    @Test
    fun everyPrefsJavaFieldHasARegistryEntry() {
        val prefs = listOf(
            File("../lorie/build/generated/java/com/termux/x11/Prefs.java"),
            File("lorie/build/generated/java/com/termux/x11/Prefs.java"),
        ).firstOrNull(File::isFile)
        assertTrue("generated Prefs.java is missing; compile :lorie first", prefs != null)
        val keys = Regex("new\\s+\\w+Preference\\(\\\"([^\"]+)\"")
            .findAll(prefs!!.readText())
            .map { it.groupValues[1] }
            .toSet()
        assertTrue("no Prefs fields parsed", keys.isNotEmpty())
        val missing = keys.filter { it !in PreferenceRegistry.byKey }
        assertTrue("Prefs.java keys missing from PreferenceRegistry: $missing", missing.isEmpty())
        val nonValue = keys.filter { PreferenceRegistry.byKey[it]?.kind in setOf(PreferenceKind.ACTION, PreferenceKind.INFO) }
        assertTrue("Prefs.java keys registered without a value type: $nonValue", nonValue.isEmpty())
    }

    @Test
    fun registryKeysAreUnique() {
        val duplicates = PreferenceRegistry.all.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
        assertTrue("duplicate registry keys: $duplicates", duplicates.isEmpty())
    }
}
