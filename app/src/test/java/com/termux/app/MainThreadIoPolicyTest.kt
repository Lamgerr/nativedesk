package com.termux.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Guards the lifecycle paths that used to block the main thread for seconds. */
class MainThreadIoPolicyTest {
    private fun source(path: String): String =
        listOf(File(path), File("../$path")).first { it.isFile }.readText()

    private fun methodBody(text: String, signature: String): String {
        val start = text.indexOf(signature)
        assertTrue("$signature not found", start >= 0)
        var depth = 0
        var opened = false
        for (i in start until text.length) {
            when (text[i]) {
                '{' -> { depth++; opened = true }
                '}' -> if (opened && --depth == 0) return text.substring(start, i + 1)
            }
        }
        return text.substring(start)
    }

    @Test
    fun applicationOnCreateDoesNotRepairLoginShellInline() {
        val text = source("app/src/main/java/com/termux/app/TermuxApplication.java")
        assertFalse(
            "ensureLoginShell must run on the IO executor",
            Regex("(?m)^\\s*NativeDeskProvisioner\\.ensureLoginShell\\(context\\);").containsMatchIn(text),
        )
        assertTrue(text.contains("IO_EXECUTOR.execute(() -> NativeDeskProvisioner.ensureLoginShell(context))"))
    }

    @Test
    fun activityOnCreateDoesNotLoadPropertiesOrPreferencesDirectly() {
        val text = source("app/src/main/java/com/termux/app/TermuxActivity.java")
        val onCreate = methodBody(text, "public void onCreate(Bundle savedInstanceState)")
        assertFalse(onCreate.contains("TermuxAppSharedPreferences.build("))
        val reload = methodBody(text, "private void reloadProperties()")
        assertTrue(reload.contains("mIoExecutor.execute"))
        assertFalse(reload.contains("mProperties.loadTermuxPropertiesFromDisk();\n\n        if"))
    }

    @Test
    fun setupPauseUsesCachedStateAndResumeUsesBackgroundLoad() {
        val text = source("app/src/main/java/com/termux/app/NativeDeskSetup.kt")
        val onPause = methodBody(text, "override fun onPause()")
        assertFalse("onPause must not read state.json", onPause.contains("stateStore.load()"))
        assertTrue(onPause.contains("stateStore.peek()"))
        val onResume = methodBody(text, "override fun onResume()")
        assertTrue(onResume.contains("withContext(Dispatchers.IO)"))
        assertTrue(onResume.contains("stateStore.peek()"))
    }

    @Test
    fun stateStoreExposesCacheAndSessionsListUsesActivityContext() {
        val state = source("app/src/main/java/com/termux/app/desktop/InstallState.kt")
        assertTrue(state.contains("fun peek()"))
        val sessions = source("app/src/main/java/com/termux/app/terminal/TermuxSessionsListViewController.java")
        assertTrue(sessions.contains("super(activity, R.layout.item_terminal_sessions_list"))
        assertFalse(sessions.contains("super(activity.getApplicationContext()"))
    }

    @Test
    fun desktopServiceCopiesSupportScriptsOffTheMainThread() {
        val text = source("app/src/main/java/com/termux/app/DesktopSessionService.kt")
        val onCreate = methodBody(text, "override fun onCreate()")
        assertTrue(onCreate.contains("worker.execute"))
        assertTrue(onCreate.contains("ensureSupportScripts(this)"))
        assertFalse(onCreate.contains("\n        NativeDeskProvisioner.ensureSupportScripts(this)\n"))
    }
}
