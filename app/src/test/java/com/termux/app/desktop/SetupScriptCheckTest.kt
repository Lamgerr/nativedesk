package com.termux.app.desktop

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SetupScriptCheckTest {
    private val bash = java.io.File("/bin/bash")

    @Test
    fun validScriptPassesSyntaxCheck() {
        val script = Files.createTempFile("nativedesk-valid", ".sh").toFile()
        script.writeText("#!/bin/bash\nif true; then\n  echo ok\nfi\n")
        assertNull(SetupScriptCheck.validate(bash, script))
    }

    @Test
    fun invalidScriptReportsTheOffendingLine() {
        val script = Files.createTempFile("nativedesk-invalid", ".sh").toFile()
        script.writeText("#!/bin/bash\necho WARNING: x (see y)\n")
        val error = SetupScriptCheck.validate(bash, script)
        assertTrue(error != null && error.contains("line 2"))
    }
}
