package com.termux.app.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SetupScriptTest {
    private val script: String = listOf(
        File("src/main/assets/nativedesk/setup-termux-desktop-nativedesk"),
        File("app/src/main/assets/nativedesk/setup-termux-desktop-nativedesk"),
    ).first { it.isFile }.readText()

    @Test
    fun packageListOnlyUsesPackagesThatExistInTermuxRepositories() {
        assertTrue(script.contains("xkeyboard-config"))
        assertFalse(script.contains("termux-x11-nightly"))
        assertFalse(Regex("\\bxorg-xset\\b").containsMatchIn(script))
    }

    @Test
    fun audioAndKeyringPackagesAreInstalled() {
        assertTrue(script.contains("pulseaudio"))
        assertTrue(script.contains("dbus"))
        assertTrue(script.contains("gnome-keyring"))
    }

    @Test
    fun xfceNotifydIsVerifiedAtItsLibexecPath() {
        assertTrue(script.contains("lib/xfce4/notifyd/xfce4-notifyd"))
        assertFalse(script.contains("xfdesktop xfsettingsd xfce4-notifyd;"))
    }

    @Test
    fun cinnamonVerificationUsesTheRealSplitSettingsDaemonBinaries() {
        assertTrue(script.contains("for program in cinnamon-session cinnamon nemo cinnamon-settings csd-xsettings"))
        assertFalse(script.contains("cinnamon-notification-daemon"))
    }

    @Test
    fun zedAndYapfastAreMandatory() {
        assertTrue(script.contains("zed desktop-file-utils proot"))
        assertTrue(script.contains("install_zed_menu_entry"))
        assertTrue(script.contains("install_yapfast"))
        assertTrue(script.contains("Exec=\$PREFIX/bin/zed"))
        assertTrue(script.contains("Exec=\$PREFIX/bin/yapfast"))
    }

    @Test
    fun settingsAndYapfastEntriesUseAbsoluteExecPaths() {
        assertTrue(script.contains("Exec=/data/data/com.termux/files/usr/bin/nativedesk-settings"))
        assertTrue(script.contains("TryExec=/data/data/com.termux/files/usr/bin/nativedesk-settings"))
        assertTrue(script.contains("TryExec=\$PREFIX/bin/yapfast"))
    }

    @Test
    fun yapfastRunsInsideProotButKeepsTheNativeX11Socket() {
        assertTrue(script.contains("proot -0 -r"))
        assertTrue(script.contains("yapfast-rootfs"))
        assertTrue(script.contains("/usr/local/bin/yapfast"))
        assertTrue(script.contains("PULSE_SERVER=\"127.0.0.1:4712\""))
        assertTrue(script.contains("-b \"\$TMP:/tmp\""))
        assertTrue(script.contains("-b \"\$TMP/.X11-unix:/tmp/.X11-unix\""))
        assertTrue(script.contains("YAPFAST_ROOTFS_URL"))
        assertTrue(script.contains("\$rootfs/bin/sh"))
    }

    @Test
    fun yapfastProotAllowsDpkgHardlinksAndRepairsRuntimeLibraries() {
        assertTrue(script.contains("--link2symlink"))
        assertTrue(script.contains(".nativedesk-runtime-ok"))
    }

    @Test
    fun configureResumeDoesNotTouchPackageIndexes() {
        assertTrue(script.contains("if [ \"\${NATIVEDESK_SKIP_PACKAGES:-0}\" != 1 ]; then\n    refresh_package_indexes"))
    }

    @Test
    fun setupScriptLogsItsVersionSoStaleCopiesAreVisible() {
        assertTrue(script.contains("NATIVEDESK_SETUP_VERSION"))
        assertTrue(script.contains("NativeDesk setup script \$NATIVEDESK_SETUP_VERSION"))
    }

    @Test
    fun packageIndexRefreshRetriesAndFallsBackToCachedIndexes() {
        assertTrue(script.contains("refresh_package_indexes()"))
        assertTrue(script.contains("attempt \$attempt/3"))
        assertTrue(script.contains("apt-cache show bash"))
        assertTrue(script.contains("using existing package indexes so setup can continue"))
    }

    @Test
    fun microphonePermissionDoesNotAbortSetup() {
        assertFalse(script.contains("|| fail \"no microphone source after permission request\""))
        assertFalse(script.contains("PulseAudio microphone source disappeared after setup."))
        assertTrue(script.contains("microphone source is not available yet"))
    }

    @Test
    fun stylePackagesAndThemeApplierAreInstalledForEveryDesktop() {
        assertTrue(script.contains("style_profile"))
        assertTrue(script.contains("theme.env"))
        assertTrue(script.contains("nativedesk-apply-theme"))
        assertTrue(script.contains("vendor_style_assets"))
        assertTrue(script.contains("arc-gtk-theme"))
        assertTrue(script.contains("papirus-icon-theme"))
        assertTrue(script.contains("fluent-gtk-theme"))
        assertTrue(script.contains("mint-themes"))
        assertTrue(script.contains("mate-themes"))
        assertTrue(script.contains("gsettings-desktop-schemas"))
    }

    @Test
    fun setupDoesNotInstallTheOldMultiInstanceLaunchers() {
        assertFalse(script.contains("tx11start"))
        assertFalse(script.contains("tx11stop"))
    }

    @Test
    fun largeDownloadsAreResumableAndChecksumVerified() {
        assertTrue(script.contains("download_verified()"))
        assertTrue(script.contains("curl -fL --retry 3 --retry-delay 5 -C -"))
        assertTrue(script.contains("\$2.part"))
        assertTrue(script.contains("checksum mismatch"))
        assertTrue(script.contains("YAPFAST_ROOTFS_SHA256"))
    }

    @Test
    fun yapfastLauncherIsSelfContainedAndExplainsFailures() {
        assertTrue(script.contains("--kill-on-exit"))
        assertTrue(script.contains("XAUTHORITY=/root/.Xauthority"))
        assertTrue(script.contains("LIBGL_ALWAYS_SOFTWARE=1"))
        assertTrue(script.contains("LP_NUM_THREADS=2"))
        assertTrue(script.contains("zenity --error"))
        assertTrue(script.contains("tail -n 12"))
        assertTrue(script.contains("MimeType=x-scheme-handler/yapfast"))
    }

    @Test
    fun yapfastRuntimeGetsDnsAndABindMountedShm() {
        assertTrue(script.contains("nameserver 1.1.1.1"))
        assertTrue(script.contains("-b /dev/shm:/dev/shm"))
        assertTrue(script.contains("apt-get install -y -qq --no-install-recommends"))
        assertTrue(script.contains("ldd /usr/local/bin/yapfast"))
    }

    @Test
    fun tlstoreToolsArePreinstalledAndVerified() {
        assertTrue(script.contains("install_tlstore"))
        assertTrue(script.contains("minisign -Q -V"))
        assertTrue(script.contains("tlstore") && script.contains("install kitten sigye"))
        assertTrue(script.contains("fastfetch-aarch64"))
        assertTrue(script.contains("d41b24b40a3bab62ec4cb3e8bd662d20facfa3d6dbb41dd7937523874b407801"))
        assertTrue(script.contains("imagemagick chafa"))
    }

    @Test
    fun zedWrapperSourcesTheRenderEnvironment() {
        assertTrue(script.contains("zed.real"))
        assertTrue(script.contains("NativeDesk zed wrapper"))
        assertTrue(script.contains(". \"\$HOME/.nativedesk/render.env\""))
    }
}
