package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AudioPipelineContractTest {
    private fun source(vararg candidates: String): String {
        val file = candidates.map(::File).firstOrNull(File::isFile)
        assertTrue("source missing: ${candidates.first()}", file != null)
        return file!!.readText()
    }

    private val setup by lazy {
        source(
            "src/main/assets/nativedesk/setup-termux-desktop-nativedesk",
            "app/src/main/assets/nativedesk/setup-termux-desktop-nativedesk",
        )
    }
    private val session by lazy {
        source("src/main/assets/nativedesk/nd-session", "app/src/main/assets/nativedesk/nd-session")
    }
    private val settings by lazy {
        source("src/main/assets/nativedesk/nativedesk-settings.py", "app/src/main/assets/nativedesk/nativedesk-settings.py")
    }
    private val secret by lazy {
        source("src/main/assets/nativedesk/nativedesk-secret", "app/src/main/assets/nativedesk/nativedesk-secret")
    }
    private val setupService by lazy {
        source(
            "src/main/java/com/termux/app/NativeDeskSetupService.kt",
            "app/src/main/java/com/termux/app/NativeDeskSetupService.kt",
        )
    }

    @Test
    fun setupHasExactlyElevenStages() {
        assertTrue(setup.contains("ND_TOTAL=11"))
        val progress = Regex("(?m)^progress \"").findAll(setup).count()
        assertEquals(11, progress)
        assertTrue(setup.contains("progress \"Configuring PulseAudio input/output\""))
        assertTrue(setup.contains("progress \"Generating rendering backend environment\""))
        assertTrue(setup.contains("progress \"Verifying audio and rendering\""))
    }

    @Test
    fun errorTrapIsPersistedToSetupLog() {
        assertTrue(setup.contains("[NativeDesk::ERROR]"))
        assertTrue(setup.contains("trap "))
        assertTrue(setup.contains(">>\"\$NATIVEDESK_LOG\""))
        assertTrue(setup.contains("\$LINENO"))
        assertTrue(setup.contains("\$BASH_COMMAND"))
        assertTrue(setup.contains("rc=\$?"))
        assertTrue(setup.contains("\"\$rc\""))
    }


    @Test
    fun planOnlyExitsBeforeAnyFullUpgrade() {
        val planExit = setup.indexOf("if [ \"\${NATIVEDESK_PLAN_ONLY:-0}\" = 1 ]; then")
        val upgrade = setup.indexOf("Full upgrade before installs")
        assertTrue(planExit >= 0)
        assertTrue(upgrade > planExit)
        assertTrue(setup.contains("--force-confold"))
        assertTrue(setup.contains("dpkg --configure -a"))
    }

    @Test
    fun repositoryIndexesAreRefreshedBeforeThePlanExits() {
        val refresh = setup.indexOf("Update package indexes after repositories")
        val planExit = setup.indexOf("NATIVEDESK_PLAN_ONLY")
        assertTrue("repository index refresh missing", refresh >= 0)
        assertTrue("refresh must happen before plan-only exits", refresh < planExit)
        assertTrue(setup.contains("mesa-demos"))
        assertTrue(setup.contains("kwin-x11"))
        assertFalse(setup.contains("pulseaudio-utils"))
        assertFalse(setup.contains("polkit-kde-agent"))
    }

    @Test
    fun packageListsDoNotContainMissingPolkitPackage() {
        val desktopLines = setup.lineSequence().filter { it.contains("selected_packages=(") }.toList()
        assertTrue(desktopLines.isNotEmpty())
        assertTrue(desktopLines.any { it.contains("procps") })
        desktopLines.forEach { line ->
            val packages = line.substringAfter("=(").substringBeforeLast(")").split(" ").filter(String::isNotBlank)
            assertFalse("polkit is not in Termux repos: $line", packages.contains("polkit"))
        }
        assertTrue(setup.contains("xorg-xauth"))
        assertTrue(setup.contains("zenity"))
        assertTrue(setup.contains("mesa-demos"))
    }

    @Test
    fun pulseConfigurationAndValidationMatchThePipeline() {
        for (module in listOf(
            "load-module module-sles-sink",
            "load-module module-native-protocol-unix",
            "load-module module-native-protocol-tcp auth-ip-acl=127.0.0.1 auth-anonymous=1 port=4712",
            "load-module module-default-device-restore",
            "load-module module-rescue-stream",
        )) assertTrue("missing $module", setup.contains(module))
        assertTrue(setup.contains("default.pa.d/nativedesk.pa"))
        assertTrue(setup.contains("pactl load-module module-sles-source"))
        assertTrue(setup.contains("pulseaudio --start --exit-idle-time=-1"))
        assertTrue(setup.contains("unset PULSE_SERVER"))
        assertTrue(setup.contains("pactl list short modules"))
        assertTrue(setup.contains("pactl list short sinks"))
        assertTrue(setup.contains("pactl list short sources"))
        assertTrue(setup.contains("render_env_set NATIVEDESK_MIC"))
        assertFalse(setup.contains("load-module module-aaudio-source"))
        assertTrue(setup.contains("\"action\":\"request_permissions\""))
        assertTrue(setup.contains("android.permission.RECORD_AUDIO"))
        assertTrue(setup.contains("if ! nativedesk-secret list"))
        assertFalse(setup.contains("|| fail \"nativedesk-secret list failed.\""))
    }

    @Test
    fun setupServiceStartsTheSecretBridge() {
        assertTrue(setupService.contains("NativeDeskDeviceBridge.start(this)"))
        assertTrue(setup.contains("if ! nativedesk-secret list"))
    }

    @Test
    fun renderingEnvironmentMapsEveryBackend() {
        assertTrue(setup.contains("GALLIUM_DRIVER virpipe"))
        assertTrue(setup.contains("NATIVEDESK_VIRGL 1"))
        assertTrue(setup.contains("virgl_test_server_android --angle-gl"))
        assertTrue(setup.contains("GALLIUM_DRIVER zink"))
        assertTrue(setup.contains("freedreno_icd.aarch64.json"))
        assertTrue(setup.contains("GALLIUM_DRIVER llvmpipe"))
        assertTrue(setup.contains("render_env_set PULSE_TCP \"127.0.0.1:4712\""))
    }

    @Test
    fun sessionSourcesRenderEnvAndDerivesPulseServer() {
        assertTrue(session.contains("[ -f \"\$HOME/.nativedesk/render.env\" ] && . \"\$HOME/.nativedesk/render.env\""))
        assertTrue(session.contains("pactl info 2>/dev/null | awk -F': ' '/Server String/"))
        assertTrue(session.contains("unset PULSE_SERVER"))
        assertTrue(session.contains("pactl load-module module-sles-source"))
        assertTrue(session.contains("NATIVEDESK_MIC"))
        assertFalse(session.contains("export PULSE_SERVER=auto"))
        assertFalse(session.contains("export PULSE_SERVER=\"unix:\$RUNTIME/pulse/native\""))
        assertTrue(session.contains("start_virgl_server"))
        assertTrue(session.contains("NATIVEDESK_VIRGL"))
    }

    @Test
    fun settingsSyncsPulseDefaultsAfterAndroidRouteChange() {
        assertTrue(settings.contains("def sync_android_audio_defaults"))
        assertTrue(settings.contains("\"sles\" in name"))
        assertTrue(settings.contains("\"pactl\", setter"))
        assertTrue(settings.contains("set-default-sink"))
        assertTrue(settings.contains("set-default-source"))
        assertTrue(settings.contains("def _audio_route_done"))
        assertEquals(5, Regex("""_audio_route_done\(resp\)""").findAll(settings).count())
    }

    @Test
    fun secretCliIsHeadlessAndDispatchesList() {
        assertTrue(secret.startsWith("#!/data/data/com.termux/files/usr/bin/python3\n"))
        assertFalse(secret.contains("import gi"))
        assertTrue(secret.contains("\"action\": \"secret_list\""))
        assertTrue(secret.contains("if command == \"list\""))
        assertTrue(File("../provisioning/test-nativedesk-secret.sh").isFile ||
            File("provisioning/test-nativedesk-secret.sh").isFile)
    }
}
