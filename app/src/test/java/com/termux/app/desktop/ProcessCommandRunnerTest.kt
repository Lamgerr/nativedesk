package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class ProcessCommandRunnerTest {
    @Test
    fun streamingReportsStdoutAndStderrAsLines() {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        val result = ProcessCommandRunner().runStreaming(
            command = listOf("/bin/sh", "-c", "printf 'out1\\nout2\\n'; printf 'err1\\n' >&2"),
            onLine = { lines += it },
        )

        assertEquals(0, result.exitCode)
        assertTrue(result.stdout.contains("out1"))
        assertTrue(result.stdout.contains("out2"))
        assertTrue(result.stderr.contains("err1"))
        assertTrue(lines.containsAll(listOf("out1", "out2", "err1")))
    }
}
