package com.termux.app

import android.Manifest
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.termux.BuildConfig
import com.termux.app.desktop.GraphicsProfiles
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.termux.R
import com.termux.app.desktop.DesktopHealthState
import com.termux.app.desktop.DesktopLog
import com.termux.app.desktop.DesktopPaths
import com.termux.app.desktop.DesktopRuntime
import com.termux.app.desktop.DesktopPhase
import com.termux.app.desktop.Diagnostics
import com.termux.app.desktop.ProcessCommandRunner
import com.termux.app.desktop.InstallGate
import com.termux.app.desktop.InstallState
import com.termux.app.desktop.InstallStatus
import com.termux.app.desktop.SetupRequest
import com.termux.app.desktop.SetupRequestStore
import com.termux.app.desktop.StateStore
import com.termux.app.desktop.StorageRequirements
import com.termux.app.desktop.checkStorage
import com.termux.app.desktop.formatBytes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private val Poppins = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_semibold, FontWeight.SemiBold),
)
private val JetBrainsMono = FontFamily(Font(R.font.jetbrains_mono_regular, FontWeight.Normal))

// Logos: Zed, Zen Browser, Firefox from Simple Icons (CC0); Discord from Font Awesome Free (CC BY 4.0). Marks belong to their owners. Chromium, Code OSS, NeoVim, VLC use generic outline placeholders.
private val LightTokens = NativeDeskTokens(Color(0xFFF4F8FF), Color(0xFFE6EDF8), Color(0xFFDBE5F4), Color(0xFF121A25), Color(0xFF4A5B72), Color(0xFF0B5FB0), Color.White, Color(0xFFD3E4FF), Color(0xFFC2CFE2), Color(0xFF0A1018), Color(0xFFC9DCF5), Color(0xFF9ECAFF), Color(0xFF6F86A6), Color(0x73142C50))
private val DarkTokens = NativeDeskTokens(Color(0xFF05080D), Color(0xFF121A25), Color(0xFF1A2433), Color(0xFFE4EBF6), Color(0xFFA3B2C7), Color(0xFF9ECAFF), Color(0xFF00315A), Color(0xFF0D3A63), Color(0xFF2A384C), Color(0xFF0A1018), Color(0xFFC9DCF5), Color(0xFF9ECAFF), Color(0xFF6F86A6), Color(0x99000000))

data class NativeDeskTokens(
    val bg: Color, val card: Color, val hi: Color, val text: Color, val t2: Color, val pri: Color,
    val onPri: Color, val sel: Color, val line: Color, val console: Color, val consoleText: Color,
    val consolePri: Color, val consoleDim: Color, val scrim: Color,
)

private data class Option(val label: String, val value: String = label, val icon: ImageVector? = null, val iconRes: Int? = null)
private data class Question(
    val key: String,
    val title: String,
    val options: List<Option>,
    val multi: Boolean = false,
    val recommended: String? = null,
    val note: String? = null,
    val condition: (Map<String, List<String>>) -> Boolean = { true },
    val freeText: Boolean = false,
    val secureText: Boolean = false,
)

private data class Recommendations(
    val desktop: String, val browser: String, val communication: String, val editor: String, val shell: String,
    val rendering: String, val renderer: String, val gpu: String, val reason: String,
    val memoryMb: Int = 0, val cpuCount: Int = 0,
)

private val DesktopEnvironments = listOf(
    Option("XFCE", "xfce"), Option("LXQt", "lxqt"), Option("Openbox", "openbox"),
    Option("MATE", "mate"), Option("Cinnamon", "cinnamon"),
    Option("KDE Plasma", "plasma"), Option("i3", "i3wm"), Option("dwm", "dwm"),
    Option("bspwm", "bspwm"), Option("Awesome", "awesome"), Option("Fluxbox", "fluxbox"),
    Option("IceWM", "icewm"), Option("Window Maker", "wmaker"),
)

private val Shells = listOf(
    Option("Zsh + Pure", "zsh-pure", Icons.Filled.Terminal), Option("Zsh + Powerlevel10k", "zsh-p10k", Icons.Filled.Terminal),
    Option("Bash + ble.sh", "bash-ble", Icons.Filled.Terminal), Option("Custom Bash", "bash", Icons.Filled.Terminal),
    Option("Termux default", "termux-default", Icons.Filled.Terminal),
)

private val RendererBackends = listOf(
    Option("VirGL + ANGLE OpenGL", "virgl_angle"), Option("VirGL GPU passthrough", "virgl"),
    Option("VirGL + ANGLE Vulkan", "virgl_vulkan"), Option("Zink over Vulkan", "zink"),
    Option("Zink legacy + VirGL server", "zink_with_mesa_zink"), Option("Zink inside VirGL", "zink_virgl"),
    Option("Freedreno KGSL + Turnip", "freedreno_kgsl"), Option("Android Vulkan ICD wrapper", "vulkan_wrapper_android"),
    Option("Android Vulkan ICD wrapper, Pipetto fork", "vulkan_wrapper_android_pipetto_crypto"),
    Option("Mesa Freedreno / Turnip", "mesa_freedreno"), Option("Software rendering", "skip"),
).map { it.copy(icon = Icons.Filled.Memory) }

private fun one(answers: Map<String, List<String>>, key: String): String = answers[key]?.firstOrNull().orEmpty()
private fun selected(answers: Map<String, List<String>>, key: String): List<String> = answers[key].orEmpty()

private fun preflightQuestions(answers: Map<String, List<String>>, rec: Recommendations, styles: List<DesktopStyle>): List<Question> = buildList {
    add(Question("de", "Desktop environment", DesktopEnvironments, recommended = rec.desktop))
    add(Question("style", "Style", styles.map { Option(it.name, it.number.toString()) }, recommended = DesktopStyleCatalog.defaultStyleNumber(one(answers, "de").ifEmpty { rec.desktop }).toString()))
    add(Question("browser", "Browser", listOf(Option("Zen Browser", "zen-browser", iconRes = R.drawable.nd_brand_zen), Option("Firefox", "firefox", iconRes = R.drawable.nd_brand_firefox), Option("Chromium", "chromium", iconRes = R.drawable.nd_icon_chromium), Option("Skip", "none", iconRes = R.drawable.nd_icon_close)), recommended = rec.browser))
    add(Question("communication", "Communication", listOf(Option("Vesktop (Discord client)", "vesktop", iconRes = R.drawable.nd_brand_discord), Option("Discordo terminal client", "discordo", Icons.Filled.Terminal), Option("Skip", "none", iconRes = R.drawable.nd_icon_close)), recommended = rec.communication))
    add(Question("editor", "Editor", listOf(Option("Zed", "zed", iconRes = R.drawable.nd_brand_zed), Option("VS Code / Code OSS", "code-oss", iconRes = R.drawable.nd_icon_code), Option("Geany", "geany", iconRes = R.drawable.nd_icon_document), Option("NeoVim", "neovim", iconRes = R.drawable.nd_icon_terminal), Option("All tested editors", "all", iconRes = R.drawable.nd_icon_code), Option("Skip", "none", iconRes = R.drawable.nd_icon_close)), recommended = rec.editor))
    if (one(answers, "editor") == "neovim" || one(answers, "editor") == "all") add(Question("nvimConfig", "NeoVim configuration", listOf(Option("Stock", "stock"), Option("NvChad", "nvchad"), Option("LazyVim", "lazyvim"), Option("Personal Neovim config", "mynvim")), recommended = "stock"))
    add(Question("media", "Media player", listOf(Option("VLC", "vlc", iconRes = R.drawable.nd_icon_play), Option("MPV", "mpv", iconRes = R.drawable.nd_icon_play), Option("Both", "all", iconRes = R.drawable.nd_icon_play), Option("Skip", "none", iconRes = R.drawable.nd_icon_close)), recommended = if (rec.memoryMb >= 3072) "all" else "vlc"))
    add(Question("photo", "Photo editor", listOf(Option("GIMP", "gimp", iconRes = R.drawable.nd_icon_document), Option("Inkscape", "inkscape", iconRes = R.drawable.nd_icon_document), Option("Both", "all", iconRes = R.drawable.nd_icon_document), Option("Skip", "none", iconRes = R.drawable.nd_icon_close)), recommended = "none"))
    add(Question("wine", "Wine", listOf(Option("Native arm64 only", "stock"), Option("Mobox (unmaintained)", "mobox"), Option("Wine Hangover", "wine_hangover"), Option("Skip", "none")), recommended = "none"))
    add(Question("shell", "Shell", Shells, recommended = rec.shell))
    if (one(answers, "shell") == "zsh-pure" || one(answers, "shell") == "zsh-p10k") add(Question("zshTheme", "Zsh theme", listOf(Option("Pure", "pure"), Option("Powerlevel10k", "p10k"), Option("Upstream theme", "td")), recommended = if (one(answers, "shell") == "zsh-p10k") "p10k" else "pure"))
    add(Question("font", "Nerd Font", listOf(Option("0xProto", "0xProto"), Option("JetBrainsMono", "JetBrainsMono"), Option("FiraCode", "FiraCode"), Option("Hack", "Hack"), Option("Meslo", "Meslo"), Option("Skip Nerd Font", "none")), recommended = "0xProto"))
    add(Question("fmTools", "File-manager tools", listOf(Option("No", "no"), Option("Yes", "yes")), recommended = "no"))
    add(Question("gfx", "Graphics", listOf(Option("Auto", "auto"), Option("Software only", "software"), Option("Manual", "manual"), Option("Keep recommended", "recommended")), recommended = rec.rendering))
    if (one(answers, "gfx") == "manual") {
        add(Question("renderer", "Rendering backend", RendererBackends, recommended = rec.renderer))
        add(Question("gpu", "Device GPU", listOf(Option("Adreno", "adreno"), Option("Mali", "mali"), Option("Xclipse", "xclipse"), Option("PowerVR / Others", "others")), recommended = rec.gpu))
        add(Question("vulkanDriver", "Vulkan driver", listOf(Option("Skip / OpenGL only", "skip"), Option("Android Vulkan ICD Wrapper", "vulkan_wrapper_android"), Option("Android Vulkan ICD Wrapper, Pipetto fork", "vulkan_wrapper_android_pipetto_crypto"), Option("Mesa Freedreno / Turnip", "mesa_freedreno"), Option("Freedreno KGSL", "freedreno_kgsl")), recommended = "skip"))
    }
    add(Question("guiMode", "Display", listOf(Option("Termux:X11", "termux_x11"), Option("Termux:X11 + VNC", "both"), Option("VNC only", "vnc")), recommended = "termux_x11"))
    // NativeDesk uses exactly one X display, :0. The old 0/1/2 choice
    // produced a server on :1 or :2 while the app connected to :0.
    add(Question("extWall", "Extra wallpapers", listOf(Option("No", "no"), Option("Yes, 1 GB+", "yes")), recommended = "no"))
    add(Question("terminalUtils", "Terminal utilities", listOf(Option("No", "no"), Option("Yes", "yes")), recommended = "no"))
    add(Question("mic", "Microphone", listOf(Option("No", "no"), Option("Yes", "yes")), recommended = "no"))
    add(Question("camera", "Camera support", listOf(Option("No", "no"), Option("VSouchi on aarch64", "yes")), recommended = "no"))
    add(Question("storage", "Storage permission", listOf(Option("Skip", "no"), Option("Request shared storage", "yes")), recommended = "yes"))
    add(Question("notifications", "Notifications permission", listOf(Option("No", "no"), Option("Yes", "yes")), recommended = "yes"))
    add(Question("startup", "Startup", listOf(Option("When app opens", "app"), Option("Do not start display", "never")), recommended = "app"))
    add(Question("distro", "Optional Linux container", listOf(Option("No", "no"), Option("Yes", "yes")), recommended = "no"))
    if (one(answers, "distro") == "yes") {
        add(Question("distroType", "Container type", listOf(Option("Proot Distro", "proot"), Option("Chroot Distro", "chroot")), recommended = "proot"))
        add(Question("distroName", "Linux distribution", listOf(Option("Debian", "debian"), Option("Ubuntu", "ubuntu"), Option("Arch", "arch"), Option("Fedora", "fedora")), recommended = "debian"))
        add(Question("accountType", "Container account type", listOf(Option("Create normal user", "user"), Option("User without password confirmation", "nopass"), Option("Root only", "root")), recommended = "user"))
        if (one(answers, "accountType") != "root") add(Question("userName", "Container username", emptyList(), recommended = "nativedesk", freeText = true))
        if (one(answers, "accountType") == "user") add(Question("userPass", "Container password", emptyList(), secureText = true, note = "At least four characters. Used only to provision the optional container."))
        add(Question("pdAudio", "Container audio", listOf(Option("No", "no"), Option("Yes", "yes")), recommended = "yes"))
        add(Question("pdHw", "Container hardware acceleration", listOf(Option("VirGL", "virgl"), Option("Turnip (Adreno)", "turnip"), Option("Freedreno KGSL (Adreno)", "freedreno_kgsl")), recommended = if (rec.gpu == "adreno") "turnip" else "virgl"))
    }
}

// Device recommendations are computed once before the preflight flow begins.

/**
 * The one launcher activity. Setup runs in NativeDeskSetupService; this
 * activity only observes it. After setup it shows a home screen with a health
 * dot. Opening the display is an explicit action (or a setting) and always
 * happens in this same task.
 */
class NativeDeskSetupActivity : ComponentActivity() {
    private var screen by mutableStateOf("loading")
    private var resumeInstall = false
    private var desktopOpening = false
    private var openDesktopJob: Job? = null
    private var homeMessage by mutableStateOf("Your desktop is ready. Open it to use Kitty and your apps inside the display.")
    private var storageMessage by mutableStateOf("")
    private var showStorageDialog by mutableStateOf(false)
    private var showPhantomDialog by mutableStateOf(false)
    private var legacyX11Installed by mutableStateOf(false)

    private val paths by lazy { DesktopPaths.fromFilesDir(filesDir) }
    private val stateStore by lazy { StateStore(paths.stateFile) }

    private fun gateOpen(): Boolean = InstallGate.isOpen(stateStore.peek(), paths.installComplete)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            val storage = withContext(Dispatchers.IO) {
                NativeDeskProvisioner.ensureTheme(this@NativeDeskSetupActivity)
                checkStorage(paths.usableSpace())
            }
            storageMessage = storage.message
            showStorageDialog = !storage.ok
        }

        setContent {
            NativeDeskSetupTheme {
                val health by DesktopRuntime.health.collectAsState()
                val diagnostics by DesktopRuntime.diagnostics.collectAsState()
                when (screen) {
                    "setup" -> NativeDeskSetupScreen(resumeInstall = resumeInstall, onSetupComplete = {
                        homeMessage = "Your desktop is ready. Open it to use Kitty and your apps inside the display."
                        screen = "home"
                    })
                    "preparing" -> NativeDeskPreparingScreen(health.message)
                    "setupFailed" -> NativeDeskSetupFailedScreen(
                        onResume = {
                            resumeInstall = true
                            screen = "setup"
                            NativeDeskSetupService.start(applicationContext)
                        },
                        onStartOver = ::startSetupOver,
                        onOpenTerminal = ::openNativeTerminal,
                    )
                    "diagnostics" -> NativeDeskDiagnosticsScreen(
                        diagnostics = diagnostics,
                        health = health,
                        onBack = { screen = "home" },
                        onCopy = ::copyDiagnostics,
                    )
                    "home" -> NativeDeskHomeScreen(
                        message = homeMessage,
                        health = health,
                        storageMessage = storageMessage,
                        legacyX11Installed = legacyX11Installed,
                        onOpenDesktop = ::openDesktop,
                        onOpenTerminal = ::openTerminalRecovery,
                        onQuickShell = ::openQuickShell,
                        onDiagnostics = { DesktopSessionService.diagnostics(applicationContext); screen = "diagnostics" },
                        onOpenSettings = ::openSettings,
                        onFixDesktop = {
                            if (gateOpen()) {
                                DesktopSessionService.repair(applicationContext)
                                openDesktop()
                            } else {
                                screen = "setup"
                                NativeDeskSetupService.start(applicationContext)
                            }
                        },
                        onCopyLog = ::copyLog,
                        safeMode = paths.safeModeFile.isFile,
                        onExitSafeMode = {
                            DesktopSessionService.exitSafeMode(applicationContext)
                            openDesktop()
                        },
                    )
                    else -> NativeDeskLoadingScreen()
                }
                if (showStorageDialog) {
                    AlertDialog(
                        onDismissRequest = { showStorageDialog = false },
                        title = { Text("More storage needed") },
                        text = { Text(storageMessage) },
                        confirmButton = { TextButton(onClick = { showStorageDialog = false }) { Text("OK") } },
                    )
                }
                if (showPhantomDialog) {
                    AlertDialog(
                        onDismissRequest = { showPhantomDialog = false },
                        title = { Text("Keep the desktop alive") },
                        text = {
                            Text(
                                "Android 12 and newer may stop background processes when memory is low. " +
                                    "Allow NativeDesk to run without battery optimization, and check the " +
                                    "Android developer options for phantom process limits if the desktop closes.",
                            )
                        },
                        confirmButton = { TextButton(onClick = { showPhantomDialog = false }) { Text("Got it") } },
                    )
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && BatteryGuidance.shouldShowPhantomGuide(this)) {
            showPhantomDialog = true
            BatteryGuidance.markPhantomGuideShown(this)
        }

        lifecycleScope.launch {
            legacyX11Installed = withContext(Dispatchers.IO) {
                try {
                    packageManager.getPackageInfo("com.termux.x11", 0)
                    true
                } catch (_: PackageManager.NameNotFoundException) {
                    false
                }
            }
            val bashReady = withContext(Dispatchers.IO) { File(File(filesDir, "usr"), "bin/bash").isFile }
            if (bashReady) routeInitial()
            else TermuxInstaller.setupBootstrapIfNeeded(this@NativeDeskSetupActivity) { routeInitial() }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val cachedGate = InstallGate.isOpen(stateStore.peek(), paths.installComplete)
            val storage = withContext(Dispatchers.IO) { checkStorage(paths.usableSpace()) }
            val gate = withContext(Dispatchers.IO) {
                InstallGate.isOpen(stateStore.load(), paths.installComplete)
            }
            storageMessage = storage.message
            if (!storage.ok && !showStorageDialog) showStorageDialog = true
            // The desktop health service must not run (or load its native display
            // dependencies) before setup has completed. Setup has its own service.
            if (cachedGate || gate) DesktopSessionService.setVisible(applicationContext, true)
        }
    }

    override fun onPause() {
        val gate = InstallGate.isOpen(stateStore.peek(), paths.installComplete)
        if (gate) DesktopSessionService.setVisible(applicationContext, false)
        super.onPause()
    }

    override fun onDestroy() {
        openDesktopJob?.cancel()
        openDesktopJob = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // A launcher tap on an existing task must resume the single session,
        // never recreate the activity or stop/start the desktop.
        if (gateOpen()) openDesktop() else routeInitial()
    }

    private fun routeInitial() {
        lifecycleScope.launch {
            val state = withContext(Dispatchers.IO) { stateStore.load() }
            val gate = InstallGate.isOpen(state, paths.installComplete)
            val finalizeDone = withContext(Dispatchers.IO) { paths.finalizeDone.isFile }
            val hasRequest = withContext(Dispatchers.IO) { paths.setupRequestFile.isFile }
            val startOnApp = getSharedPreferences("nativedesk-preflight", Context.MODE_PRIVATE)
                .getBoolean("startOnApp", false)
            withContext(Dispatchers.Main) {
                when {
                    !gate || !finalizeDone -> {
                        if (state.status == InstallStatus.FAILED) {
                            // A failed install is a dead end if every launch
                            // restarts the service and the questionnaire. Let
                            // the user resume from the failed step, start over,
                            // or open a recovery terminal.
                            resumeInstall = false
                            screen = "setupFailed"
                        } else {
                            resumeInstall = state.status == InstallStatus.RUNNING || state.isComplete
                            screen = "setup"
                            // Starting setup before the questionnaire has written
                            // a request made SetupEngine report NO_REQUEST and
                            // marked a fresh install FAILED. Only resume when
                            // there is something to resume or finalize.
                            if (state.isComplete || hasRequest) NativeDeskSetupService.start(applicationContext)
                        }
                    }
                    startOnApp || paths.desktopRequested.isFile -> openDesktop()
                    else -> screen = "home"
                }
            }
        }
    }

    private fun startSetupOver() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                stateStore.save(InstallState())
                runCatching { paths.setupRequestFile.delete() }
                runCatching { paths.installComplete.delete() }
                runCatching { paths.finalizeDone.delete() }
            }
            resumeInstall = false
            screen = "setup"
        }
    }

    fun openDesktop() {
        if (!gateOpen()) {
            resumeInstall = true
            screen = "setup"
            NativeDeskSetupService.start(applicationContext)
            return
        }
        if (desktopOpening) return
        desktopOpening = true
        // The boot logo belongs to a cold start, not every launcher tap.
        if (!bootLogoShown) {
            bootLogoShown = true
            screen = "preparing"
        }
        BatteryGuidance.requestOnce(applicationContext)
        openDesktopJob = lifecycleScope.launch {
            val storage = withContext(Dispatchers.IO) { checkStorage(paths.usableSpace()) }
            if (!storage.ok) {
                desktopOpening = false
                storageMessage = storage.message
                showStorageDialog = true
                screen = "home"
                return@launch
            }
            NativeDeskDeviceBridge.start(applicationContext)
            DesktopSessionService.ensureRunning(applicationContext, false, allowStart = true)
            val state = withTimeoutOrNull(90_000L) {
                DesktopRuntime.state.first {
                    it.status == DesktopPhase.RUNNING || it.status == DesktopPhase.DEGRADED || it.status == DesktopPhase.FAILED
                }
            } ?: DesktopRuntime.state.value
            desktopOpening = false
            if ((state.status == DesktopPhase.RUNNING || state.status == DesktopPhase.DEGRADED) && tryOpenDisplay()) {
                finish()
            } else {
                homeMessage = state.message
                screen = "home"
            }
        }
    }

    /** Opens the single in-app X11 display activity in the launcher task. */
    private fun tryOpenDisplay(): Boolean {
        val component = ComponentName(BuildConfig.APPLICATION_ID, "com.termux.x11.MainActivity")
        return try {
            packageManager.getActivityInfo(component, 0)
            startActivity(
                Intent().setComponent(component).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
            )
            true
        } catch (throwable: Throwable) {
            android.util.Log.e("NativeDesk", "Could not open the display", throwable)
            false
        }
    }

    private val terminalLauncher by lazy {
        TerminalLauncher(
            paths = paths,
            runner = ProcessCommandRunner(),
            renderer = {
                if (paths.renderingMode.isFile && paths.renderingMode.readText().trim() == "software") "software" else "hardware"
            },
        )
    }

    /** Primary: Kitty inside the existing X11 session. Fallback: the native view. */
    private fun openTerminalRecovery() {
        if (!gateOpen()) {
            screen = "setup"
            NativeDeskSetupService.start(applicationContext)
            return
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                terminalLauncher.open(
                    ensureRunning = {
                        DesktopSessionService.ensureRunning(applicationContext, false, allowStart = true)
                        withTimeoutOrNull(20_000L) {
                            DesktopRuntime.state.first {
                                it.status == DesktopPhase.RUNNING || it.status == DesktopPhase.DEGRADED || it.status == DesktopPhase.FAILED
                            }
                        }?.status.let { it == DesktopPhase.RUNNING || it == DesktopPhase.DEGRADED }
                    },
                    onKittyReady = {
                        runOnUiThread {
                            if (tryOpenDisplay()) finish()
                        }
                    },
                )
            }
            if (result.strategy == TerminalStrategy.NATIVE) {
                Toast.makeText(this@NativeDeskSetupActivity, result.message, Toast.LENGTH_SHORT).show()
                openNativeTerminal()
            }
        }
    }

    private fun openQuickShell() {
        openNativeTerminal()
    }

    private fun openNativeTerminal() {
        startActivity(
            Intent(this, TermuxActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ),
        )
        finish()
    }

    private fun copyDiagnostics() {
        val text = formatDiagnostics(DesktopRuntime.diagnostics.value, DesktopRuntime.state.value)
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("NativeDesk diagnostics", text))
        Toast.makeText(this, "Diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    private fun openSettings() {
        startActivity(
            Intent().setComponent(ComponentName(this, "com.termux.app.activities.SettingsActivity")).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ),
        )
    }

    private fun copyLog() {
        val text = DesktopLog.read(paths).ifBlank { "No log has been written yet." }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("NativeDesk log", text))
        Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val ACTION_OPEN_DESKTOP = "com.termux.app.OPEN_DESKTOP"
        @Volatile private var bootLogoShown = false
    }
}

@Composable fun NativeDeskSetupTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme(); val context = LocalContext.current; val dynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme = when { dynamic && dark -> dynamicDarkColorScheme(context); dynamic -> dynamicLightColorScheme(context); dark -> darkColorScheme(primary = DarkTokens.pri, onPrimary = DarkTokens.onPri, background = DarkTokens.bg, surface = DarkTokens.card, onSurface = DarkTokens.text, onSurfaceVariant = DarkTokens.t2, surfaceVariant = DarkTokens.hi, outline = DarkTokens.line, secondaryContainer = DarkTokens.sel); else -> lightColorScheme(primary = LightTokens.pri, onPrimary = LightTokens.onPri, background = LightTokens.bg, surface = LightTokens.card, onSurface = LightTokens.text, onSurfaceVariant = LightTokens.t2, surfaceVariant = LightTokens.hi, outline = LightTokens.line, secondaryContainer = LightTokens.sel) }
    MaterialTheme(
        colorScheme = scheme,
        typography = Typography(),
        shapes = Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(12.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp), RoundedCornerShape(32.dp)),
        content = content,
    )
}

@Composable fun NativeDeskSetupScreen(resumeInstall: Boolean = false, onSetupComplete: () -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val haptic = LocalHapticFeedback.current; val tokens = if (isSystemInDarkTheme()) DarkTokens else LightTokens
    val prefs = remember { context.getSharedPreferences("nativedesk-preflight", Context.MODE_PRIVATE) }; val rec = remember { recommendations(context) }
    val freeBytes = remember { DesktopPaths.fromFilesDir(context.filesDir).usableSpace() }
    val storage = remember(freeBytes) { checkStorage(freeBytes) }
    var answers by rememberSaveable { mutableStateOf(initialAnswers(rec)) }; var step by rememberSaveable { mutableStateOf(-1) }; var editingFromReview by rememberSaveable { mutableStateOf(false) }; var mode by rememberSaveable { mutableStateOf(if (resumeInstall) "run" else "quiz") }
    var storageError by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0f) }; var timeLeft by remember { mutableStateOf(360) }; var consoleLines by remember { mutableStateOf(listOf<ConsoleLine>()) }; val scrollState = rememberScrollState()
    var styles by remember { mutableStateOf(listOf(DesktopStyle(0, "Stock", emptyList()))) }
    var stylesLoading by remember { mutableStateOf(true) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    fun save(key: String, value: List<String>) { answers = answers + (key to value); prefs.edit().putStringSet(key, value.toSet()).apply() }
    fun choose(q: Question, value: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        save(q.key, listOf(value))
        if (q.key == "de") {
            save("style", listOf(DesktopStyleCatalog.defaultStyleNumber(value).toString()))
        }
    }
    fun toggle(q: Question, value: String) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); val current = selected(answers, q.key).toMutableList(); if (value in current) current.remove(value) else current.add(value); current.sort(); save(q.key, current) }
    fun free(key: String, value: String) { save(key, listOf(value)) }

    // The exact questions for this moment. Future questions depend on earlier answers but are never introduced after installation begins.
    val questions = preflightQuestions(answers, rec, styles); val total = questions.size

    LaunchedEffect(one(answers, "de")) {
        stylesLoading = true
        try {
            val desktop = one(answers, "de").ifEmpty { rec.desktop }
            val loadedStyles = DesktopStyleCatalog.load(context.applicationContext, desktop)
            styles = loadedStyles
            if (loadedStyles.none { it.number.toString() == one(answers, "style") }) {
                val defaultStyle = DesktopStyleCatalog.defaultStyleNumber(desktop)
                save("style", listOf(if (loadedStyles.any { it.number == defaultStyle }) defaultStyle.toString() else "0"))
            }
        } finally {
            stylesLoading = false
        }
    }

    fun startInstallation() {
        if (!storage.ok) {
            storageError = storage.message
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress); val snapshot = answers; val chosenPermissions = buildSet { if (one(snapshot, "storage") == "yes") add("Storage"); if (one(snapshot, "notifications") == "yes") add("Notifications"); if (one(snapshot, "mic") == "yes") add("Microphone"); if (one(snapshot, "camera") == "yes") add("Camera") }
        val permissions = mutableListOf<String>(); if ("Notifications" in chosenPermissions && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) permissions += Manifest.permission.POST_NOTIFICATIONS; if ("Microphone" in chosenPermissions) permissions += Manifest.permission.RECORD_AUDIO; if ("Camera" in chosenPermissions) permissions += Manifest.permission.CAMERA
        if ("Storage" in chosenPermissions) { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { permissions += listOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO) } else { permissions += Manifest.permission.READ_EXTERNAL_STORAGE; if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) permissions += Manifest.permission.WRITE_EXTERNAL_STORAGE } }
        if (permissions.isNotEmpty()) permissionLauncher.launch(permissions.distinct().toTypedArray())

        val generated = renderProfile(snapshot, styles); val extraPackages = renderPackages(snapshot); val deName = one(snapshot, "de").ifEmpty { "xfce" }
        val shellName = when (one(snapshot, "shell")) { "zsh-pure", "zsh-p10k" -> "zsh"; "bash-ble" -> "bash_with_ble"; "bash" -> "bash"; "termux-default" -> "termux_bash"; else -> "zsh" }
        val zshTheme = when { one(snapshot, "shell") == "zsh-p10k" -> "p10k_zsh"; one(snapshot, "shell") == "zsh-pure" -> "pure_zsh"; one(snapshot, "zshTheme") == "p10k" -> "p10k_zsh"; one(snapshot, "zshTheme") == "td" -> "td_zsh"; else -> "pure_zsh" }
        val rendering = one(snapshot, "gfx").ifEmpty { rec.rendering }; val renderer = when (rendering) { "software" -> "skip"; "manual" -> one(snapshot, "renderer").ifEmpty { rec.renderer }; else -> rec.renderer }; val effectiveRendering = if (rendering == "software") "no" else "y"
        val env = mapOf("chosen_shell_name" to shellName, "selected_zsh_theme_name" to zshTheme, "enable_hw_acc" to effectiveRendering, "termux_hw_answer" to renderer, "GPU_NAME" to one(snapshot, "gpu").ifEmpty { rec.gpu }, "de_name" to deName, "de_startup" to desktopStartup(deName), "exp_termux_vulkan_hw_answer" to if (rendering == "manual") one(snapshot, "vulkanDriver").ifEmpty { "skip" } else if (rec.gpu == "adreno") "mesa_freedreno" else "skip")
        prefs.edit().putBoolean("startOnApp", one(snapshot, "startup") != "never").putString("renderingMode", rendering).apply()

        mode = "run"; consoleLines = emptyList(); progress = 0f; timeLeft = 360
        scope.launch {
            withFrameNanos { }
            try {
                withContext(Dispatchers.IO) {
                    val script = NativeDeskProvisioner.prepareProvisioning(context, generated, extraPackages)
                    val paths = DesktopPaths.fromFilesDir(context.filesDir)
                    SetupRequestStore(paths.setupRequestFile).write(SetupRequest(script.absolutePath, env))
                    NativeDeskSetupService.start(context.applicationContext)
                }
            } catch (e: Exception) {
                mode = "failed"
                consoleLines = consoleLines + ConsoleLine(e.message ?: e.toString(), ConsoleStyle.Error)
            }
        }
    }

    // The foreground service owns setup. Reattach to its snapshot after a
    // rotation, a return from background or a process restart.
    LaunchedEffect(mode) {
        if (mode != "run") return@LaunchedEffect
        SetupRuntime.snapshot.collect { snapshot ->
            consoleLines = snapshot.lines
            progress = snapshot.fraction
            if (snapshot.message.isNotBlank()) timeLeft = 0
            when (snapshot.status) {
                InstallStatus.COMPLETE -> onSetupComplete()
                InstallStatus.FAILED -> mode = "failed"
                else -> Unit
            }
        }
    }

    fun back() { if (mode == "run") return; if (mode == "failed") { mode = "quiz"; step = -1; return }; if (editingFromReview) { step = total; editingFromReview = false } else if (step >= 0) step-- }
    fun next() { if (step < total) { step = if (editingFromReview) total else step + 1; editingFromReview = false } else startInstallation() }
    BackHandler(enabled = step >= 0 || editingFromReview) { back() }; LaunchedEffect(step, mode) { scrollState.scrollTo(0) }

    if (storageError.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { storageError = "" },
            title = { Text("More storage needed") },
            text = { Text(storageError) },
            confirmButton = { TextButton(onClick = { storageError = "" }) { Text("OK") } },
        )
    }

    if (mode == "run") { FullScreenInstallation("Installing", consoleLines, progress, tokens, timeLeft, isRunning = true); return }
    if (mode == "failed") { FullScreenInstallation("Installation failed", consoleLines, progress, tokens, 0, timeLeftLabel = "Stopped"); return }

    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize().background(tokens.bg).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().fillMaxSize().align(Alignment.TopCenter)
                .padding(horizontal = 16.dp)
                .padding(bottom = 88.dp + navInset + 24.dp)
                .verticalScroll(scrollState),
        ) {
            Text(
                if (storage.ok) {
                    "Storage check: ${formatBytes(storage.freeBytes)} free (${formatBytes(StorageRequirements.SETUP_REQUIRED_BYTES)} required)."
                } else {
                    "Storage check failed: ${formatBytes(storage.freeBytes)} free. " +
                        "At least ${formatBytes(StorageRequirements.SETUP_REQUIRED_BYTES)} is required."
                },
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
                style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, lineHeight = 20.sp),
                color = if (storage.ok) tokens.t2 else Color(0xFFB3261E),
            )
            AnimatedContent(step, transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) }, label = "setup-step") { current ->
                Column(Modifier.fillMaxWidth()) {
                    when {
                        current < 0 -> Intro(tokens)
                        current < total -> QuestionScreen(questions[current], selected(answers, questions[current].key), tokens, ::choose, ::toggle, ::free, current, total, styles)
                        else -> Review(questions, answers, tokens) { q -> step = questions.indexOf(q); editingFromReview = true }
                    }
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .height(112.dp + navInset)
                .background(Brush.verticalGradient(listOf(Color.Transparent, tokens.bg.copy(alpha = 0.96f)))),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Dock(step, total, editingFromReview, tokens, ::back, ::next,
                if (step < 0) "Start setup" else if (step < total) if (editingFromReview) "Done" else "Next" else "Install",
                enabled = questions.getOrNull(step)?.key != "style" || !stylesLoading)
        }
    }
}

private fun initialAnswers(rec: Recommendations): Map<String, List<String>> = mapOf(
    "de" to listOf(rec.desktop), "style" to listOf(DesktopStyleCatalog.defaultStyleNumber(rec.desktop).toString()), "browser" to listOf(rec.browser), "communication" to listOf(rec.communication), "editor" to listOf(rec.editor), "nvimConfig" to listOf("stock"), "media" to listOf("none"), "photo" to listOf("none"), "wine" to listOf("none"), "shell" to listOf(rec.shell), "zshTheme" to listOf("pure"), "font" to listOf("0xProto"), "fmTools" to listOf("no"), "gfx" to listOf(rec.rendering), "renderer" to listOf(rec.renderer), "gpu" to listOf(rec.gpu), "vulkanDriver" to listOf("skip"), "guiMode" to listOf("termux_x11"), "extWall" to listOf("no"), "terminalUtils" to listOf("no"), "mic" to listOf("no"), "camera" to listOf("no"), "storage" to listOf("yes"), "notifications" to listOf("yes"), "startup" to listOf("app"), "distro" to listOf("no"), "distroType" to listOf("proot"), "distroName" to listOf("debian"), "accountType" to listOf("user"), "userName" to listOf("nativedesk"), "userPass" to listOf(""), "pdAudio" to listOf("no"), "pdHw" to listOf("virgl"),
)

private fun renderProfile(a: Map<String, List<String>>, styles: List<DesktopStyle>): String {
    val deName = one(a, "de").ifEmpty { "xfce" }; val shellName = when (one(a, "shell")) { "zsh-pure", "zsh-p10k" -> "zsh"; "bash-ble" -> "bash_with_ble"; "bash" -> "bash"; "termux-default" -> "termux_bash"; else -> "zsh" }; val zshTheme = if (one(a, "shell") == "zsh-p10k" || one(a, "zshTheme") == "p10k") "p10k_zsh" else if (one(a, "zshTheme") == "td") "td_zsh" else "pure_zsh"; val rendering = one(a, "gfx").ifEmpty { "auto" }; val renderer = if (rendering == "software") "skip" else if (rendering == "manual") one(a, "renderer").ifEmpty { "virgl_angle" } else recRenderer(a); val hw = if (rendering == "software") "n" else "y"; val gui = one(a, "guiMode").ifEmpty { "termux_x11" }
    return buildString {
        val styleNumber = one(a, "style").ifEmpty { "0" }
        val styleName = styles.firstOrNull { it.number.toString() == styleNumber }?.name ?: "Stock"
        appendLine("PACKAGE_MANAGER=apt"); appendLine("display_number=0"); appendLine("gui_mode=$gui"); appendLine("de_name=$deName"); appendLine("de_startup=${desktopStartup(deName)}"); appendLine("themes_folder=${themeFolder(deName)}"); appendLine("icons_folder=${iconFolder(deName)}"); appendLine("style_answer=$styleNumber"); appendLine("style_name=$styleName"); appendLine("de_on_startup=n"); appendLine("graphics_backend=auto"); appendLine("default_gui_mode=${if (gui == "vnc") "vnc" else "termux_x11"}"); appendLine("enable_hw_acc=$hw"); appendLine("GPU_NAME=${one(a, "gpu").ifEmpty { recommendationsGpu() }}"); appendLine("exp_termux_vulkan_hw_answer=${if (rendering == "manual") one(a, "vulkanDriver").ifEmpty { "skip" } else if (renderer == "zink") "mesa_freedreno" else "skip"}"); appendLine("termux_hw_answer=$renderer"); appendLine("enable_mic=${yn(one(a, "mic"))}"); appendLine("enable_vsouchi=${yn(one(a, "camera"))}"); appendLine("installed_browser=skip"); appendLine("installed_ide=skip"); appendLine("installed_media_player=skip"); appendLine("installed_photo_editor=skip"); appendLine("installed_wine=skip"); appendLine("chosen_shell_name=$shellName"); appendLine("selected_zsh_theme_name=$zshTheme"); appendLine("sel_base_name=${one(a, "font").ifEmpty { "0xProto" }}"); appendLine("terminal_utility_setup_answer=${yn(one(a, "terminalUtils"))}"); appendLine("fm_tools=${yn(one(a, "fmTools"))}"); appendLine("ext_wall_answer=${yn(one(a, "extWall"))}"); appendLine("distro_add_answer=${yn(one(a, "distro"))}")
        if (one(a, "distro") == "yes") { appendLine("selected_distro_type=${one(a, "distroType").ifEmpty { "proot" }}"); appendLine("selected_distro=${one(a, "distroName").ifEmpty { "debian" }}"); appendLine("pd_audio_config_answer=${yn(one(a, "pdAudio"))}"); appendLine("pd_useradd_answer=${if (one(a, "accountType") == "root") "n" else "y"}"); appendLine("pd_hw_answer=${one(a, "pdHw").ifEmpty { "virgl" }}"); if (one(a, "accountType") != "root") appendLine("user_name=${safeName(one(a, "userName").ifEmpty { "nativedesk" })}"); if (one(a, "accountType") == "user") appendLine("pass=${one(a, "userPass")}") }
    }
}

private fun recRenderer(a: Map<String, List<String>>): String = one(a, "renderer").ifEmpty { "virgl_angle" }
private fun recommendationsGpu(): String = "others"
private fun safeName(value: String): String = value.lowercase().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(32).ifEmpty { "nativedesk" }
private fun yn(value: String): String = if (value == "yes" || value == "y") "y" else "n"

private fun renderPackages(a: Map<String, List<String>>): String {
    val packages = mutableListOf<String>(); fun add(name: String) { if (name != "none" && name.isNotEmpty()) packages += name }
    when (one(a, "browser")) { "zen-browser" -> add("zen-browser"); "firefox" -> add("firefox"); "chromium" -> add("chromium") }; when (one(a, "communication")) { "vesktop" -> add("vesktop"); "discordo" -> add("discordo") }; when (one(a, "editor")) { "zed" -> add("zed"); "code-oss" -> add("code-oss"); "geany" -> add("geany"); "neovim" -> add("neovim"); "all" -> { add("zed"); add("code-oss"); add("geany"); add("neovim") } }; when (one(a, "media")) { "vlc" -> add("vlc"); "mpv" -> add("mpv"); "all" -> { add("vlc"); add("mpv") } }; when (one(a, "photo")) { "gimp" -> add("gimp"); "inkscape" -> add("inkscape"); "all" -> { add("gimp"); add("inkscape") } }; when (one(a, "wine")) { "stock" -> add("wine-stable"); "mobox" -> add("mobox"); "wine_hangover" -> add("wine-hangover") }; return packages.distinct().sorted().joinToString("\n") + if (packages.isEmpty()) "" else "\n"
}

private fun desktopStartup(de: String): String = when (de) { "xfce" -> "xfce4-session"; "lxqt" -> "lxqt-session"; "openbox" -> "openbox-session"; "mate" -> "mate-session"; "gnome" -> "gnome-session"; "cinnamon" -> "cinnamon-session"; "plasma" -> "startplasma-x11"; "i3wm" -> "i3"; "dwm" -> "dwm"; "bspwm" -> "bspwm"; "awesome" -> "awesome"; "fluxbox" -> "fluxbox"; "icewm" -> "icewm"; "wmaker" -> "wmaker"; else -> "xfce4-session" }
private fun themeFolder(de: String): String = if (de == "xfce" || de == "mate") "\$HOME/.themes" else "\$PREFIX/share/themes"; private fun iconFolder(de: String): String = if (de == "xfce" || de == "mate") "\$HOME/.icons" else "\$PREFIX/share/icons"

@Composable private fun Intro(tokens: NativeDeskTokens) {
    Column(
        Modifier.fillMaxWidth().fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NativeDeskLogo(104.dp)
        Spacer(Modifier.height(28.dp))
        Text("NativeDesk", style = TextStyle(fontFamily = Poppins, fontSize = 44.sp, fontWeight = FontWeight.Medium), color = tokens.text)
        Spacer(Modifier.height(24.dp))
        Text(
            "Before you start",
            style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium),
            color = tokens.text,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "• At least 5 GB of free storage\n" +
                "• A stable network connection\n" +
                "• Setup continues if you leave the app",
            style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, lineHeight = 22.sp),
            color = tokens.t2,
        )
    }
}

@Composable private fun QuestionScreen(
    question: Question,
    rawSelected: List<String>,
    tokens: NativeDeskTokens,
    choose: (Question, String) -> Unit,
    toggle: (Question, String) -> Unit,
    freeText: (String, String) -> Unit,
    currentStep: Int,
    total: Int,
    styles: List<DesktopStyle>,
) {
    SegmentedProgress(currentStep, total, tokens)
    Spacer(Modifier.height(28.dp))
    Text(question.title, Modifier.padding(horizontal = 8.dp), style = TextStyle(fontFamily = Poppins, fontSize = 34.sp, fontWeight = FontWeight.Medium, lineHeight = 37.sp, letterSpacing = (-0.34).sp), color = tokens.text)
    Spacer(Modifier.height(16.dp))
    if (question.freeText || question.secureText) {
        Surface(Modifier.fillMaxWidth().padding(2.dp), RoundedCornerShape(28.dp), tokens.card) {
            BasicTextField(rawSelected.firstOrNull().orEmpty(), { freeText(question.key, it) }, Modifier.fillMaxWidth().padding(20.dp),
                textStyle = TextStyle(fontFamily = Poppins, fontSize = 17.sp, color = tokens.text),
                keyboardOptions = KeyboardOptions(keyboardType = if (question.secureText) KeyboardType.Password else KeyboardType.Text),
                visualTransformation = if (question.secureText) PasswordVisualTransformation() else VisualTransformation.None, singleLine = true)
        }
        if (question.secureText) {
            Spacer(Modifier.height(8.dp))
            Text("At least four characters.", Modifier.padding(horizontal = 8.dp), color = tokens.t2, style = TextStyle(fontFamily = Poppins, fontSize = 14.sp))
        }
    } else if (question.key == "style") {
        StyleQuestion(styles, rawSelected.firstOrNull().orEmpty(), tokens, question.recommended.orEmpty()) {
            choose(question, it)
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            question.options.forEachIndexed { index, option ->
                val shape = when {
                    question.options.size == 1 -> RoundedCornerShape(28.dp)
                    index == 0 -> RoundedCornerShape(28.dp, 28.dp, 6.dp, 6.dp)
                    index == question.options.lastIndex -> RoundedCornerShape(6.dp, 6.dp, 28.dp, 28.dp)
                    else -> RoundedCornerShape(6.dp)
                }
                OptionRow(option, option.value in rawSelected, question.multi, shape, tokens, question.recommended == option.value) {
                    if (question.multi) toggle(question, option.value) else choose(question, option.value)
                }
            }
        }
    }
}

@Composable private fun Review(questions: List<Question>, answers: Map<String, List<String>>, tokens: NativeDeskTokens, edit: (Question) -> Unit) { SegmentedProgress(questions.size - 1, questions.size, tokens, true); Spacer(Modifier.height(40.dp)); Text("Ready to install?", Modifier.padding(horizontal = 8.dp), style = TextStyle(fontFamily = Poppins, fontSize = 34.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.34).sp), color = tokens.text); Spacer(Modifier.height(28.dp)); Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) { questions.forEachIndexed { index, question -> val shape = if (index == 0) RoundedCornerShape(28.dp, 28.dp, 6.dp, 6.dp) else if (index == questions.lastIndex) RoundedCornerShape(6.dp, 6.dp, 28.dp, 28.dp) else RoundedCornerShape(6.dp); val raw = answers[question.key].orEmpty(); val value = if (question.secureText) if (raw.firstOrNull().isNullOrEmpty()) "None" else "Set" else raw.map { r -> question.options.firstOrNull { it.value == r }?.label ?: r }.joinToString(", ").ifEmpty { "None" }; Surface(Modifier.fillMaxWidth().heightIn(min = 92.dp).clip(shape).clickable(role = Role.Button) { edit(question) }, shape, tokens.card) { Row(Modifier.padding(start = 20.dp, end = 22.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) { Text(question.title, Modifier.weight(1f), style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium), color = tokens.text, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(value, Modifier.weight(1f, fill = false), style = TextStyle(fontFamily = Poppins, fontSize = 14.5.sp), color = tokens.t2, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End) } } } } }

@Composable private fun OptionRow(option: Option, selected: Boolean, multi: Boolean, shape: RoundedCornerShape, tokens: NativeDeskTokens, recommended: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) tokens.sel else tokens.card, label = "option-bg")
    Surface(Modifier.fillMaxWidth().heightIn(min = 92.dp).clip(shape).toggleable(selected, role = if (multi) Role.Checkbox else Role.RadioButton, onValueChange = { onClick() }), shape, bg) {
        Row(Modifier.padding(start = 20.dp, end = 18.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (option.iconRes != null || option.icon != null) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(tokens.pri), contentAlignment = Alignment.Center) {
                    if (option.iconRes != null) Image(painterResource(option.iconRes), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(tokens.onPri))
                    else option.icon?.let { Icon(it, null, Modifier.size(24.dp), tokens.onPri) }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(option.label, style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp), color = tokens.text)
                if (recommended) Text("Recommended", style = TextStyle(fontFamily = Poppins, fontSize = 11.sp), color = tokens.t2)
            }
            if (selected) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(tokens.pri), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tokens.onPri)
                }
            }
        }
    }
}

@Composable private fun StyleQuestion(
    styles: List<DesktopStyle>,
    selectedValue: String,
    tokens: NativeDeskTokens,
    recommendedValue: String,
    onSelect: (String) -> Unit,
) {
    var viewerIndex by remember { mutableIntStateOf(-1) }
    var unavailablePreviewUrls by remember { mutableStateOf(emptySet<String>()) }
    val viewerPages = remember(styles) {
        styles.flatMap { style ->
            if (style.previewUrls.isEmpty()) listOf(style to null)
            else style.previewUrls.map { style to it }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        styles.forEach { style ->
            val selected = style.number.toString() == selectedValue
            val previewUrl = style.previewUrls.firstOrNull { it !in unavailablePreviewUrls }
            Surface(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { onSelect(style.number.toString()) },
                shape = RoundedCornerShape(20.dp),
                color = if (selected) tokens.sel else tokens.card,
            ) {
                Column(Modifier.padding(10.dp)) {
                    if (previewUrl != null) {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp))
                                .clickable {
                                    val styleIndex = styles.indexOf(style)
                                    val imageIndex = style.previewUrls.indexOf(previewUrl).coerceAtLeast(0)
                                    viewerIndex = styles.take(styleIndex).sumOf { maxOf(1, it.previewUrls.size) } + imageIndex
                                },
                        ) {
                            StylePreviewImage(previewUrl, Modifier.fillMaxSize(), tokens) {
                                unavailablePreviewUrls = unavailablePreviewUrls + previewUrl
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(style.name, Modifier.weight(1f), style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium), color = tokens.text)
                        if (style.number.toString() == recommendedValue) {
                            Text("Recommended", style = TextStyle(fontFamily = Poppins, fontSize = 11.sp), color = tokens.t2)
                        }
                        if (selected) {
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.size(24.dp).clip(CircleShape).background(tokens.pri), contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tokens.onPri)
                            }
                        }
                    }
                }
            }
        }
    }

    if (viewerIndex >= 0 && styles.isNotEmpty()) {
        Dialog(
            onDismissRequest = { viewerIndex = -1 },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            val pagerState = rememberPagerState(initialPage = viewerIndex, pageCount = { viewerPages.size })
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                    val (style, imageUrl) = viewerPages[page]
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        if (imageUrl != null) {
                            StylePreviewImage(imageUrl, Modifier.fillMaxWidth().aspectRatio(16f / 9f), tokens) {
                                unavailablePreviewUrls = unavailablePreviewUrls + imageUrl
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(style.name, color = Color.White, style = TextStyle(fontFamily = Poppins, fontSize = 18.sp))
                    }
                }
                IconButton(onClick = { viewerIndex = -1 }, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).size(48.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Close preview", tint = Color.White)
                }
            }
        }
    }
}

@Composable private fun StylePreviewImage(url: String, modifier: Modifier, tokens: NativeDeskTokens, onUnavailable: () -> Unit = {}) {
    val context = LocalContext.current
    var bitmap by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var loaded by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        bitmap = DesktopStyleCatalog.loadPreview(context.applicationContext, url)
        loaded = true
        if (bitmap == null) onUnavailable()
    }
    Box(modifier.background(tokens.hi), contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(bitmap!!.asImageBitmap(), contentDescription = "Desktop style preview", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (!loaded) {
            val transition = rememberInfiniteTransition(label = "style-preview-shimmer")
            val phase by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1200), RepeatMode.Restart), label = "shimmer-phase")
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        listOf(tokens.hi, tokens.card, tokens.hi),
                        startX = phase * 900f - 450f,
                        endX = phase * 900f + 450f,
                    ),
                ),
            )
        }
    }
}

@Composable private fun SegmentedProgress(current: Int, total: Int, tokens: NativeDeskTokens, allOn: Boolean = false) {
    LinearProgressIndicator(
        progress = { if (allOn) 1f else ((current + 1).toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(3.dp).clip(RoundedCornerShape(2.dp)),
        color = tokens.pri,
        trackColor = tokens.hi,
    )
}

@Composable private fun Dock(step: Int, total: Int, editing: Boolean, tokens: NativeDeskTokens, back: () -> Unit, next: () -> Unit, label: String, enabled: Boolean = true) { Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).systemBarsPadding(), contentAlignment = Alignment.Center) { Row(Modifier.widthIn(max = 416.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { if (step >= 0) IconButton(back, Modifier.size(64.dp).clip(CircleShape).background(tokens.card)) { Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(28.dp), tint = tokens.text) }; Button(next, Modifier.weight(1f).height(64.dp), enabled = enabled, shape = RoundedCornerShape(32.dp), colors = ButtonDefaults.buttonColors(tokens.pri, tokens.onPri), contentPadding = PaddingValues(0.dp)) { Text(label, style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis) } } } }

@Composable private fun FullScreenInstallation(title: String, lines: List<ConsoleLine>, progress: Float, tokens: NativeDeskTokens, timeLeft: Int, timeLeftLabel: String? = null, isRunning: Boolean = false) { val animated by animateFloatAsState(progress.coerceIn(0f, 1f), label = "progress"); val scroll = rememberScrollState(); LaunchedEffect(lines.size) { scroll.scrollTo(Int.MAX_VALUE) }; Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) { Row(Modifier.padding(top = 44.dp, start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) { NativeDeskLogo(68.dp); Text(title, style = TextStyle(fontFamily = Poppins, fontSize = 34.sp, fontWeight = FontWeight.Medium, lineHeight = 37.sp), color = tokens.text) }; Spacer(Modifier.height(28.dp)); Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(28.dp)).background(Color(0xFF0A1018)).padding(horizontal = 22.dp, vertical = 20.dp)) { Column(Modifier.fillMaxSize().verticalScroll(scroll)) { lines.forEach { Text(it.text, style = TextStyle(fontFamily = JetBrainsMono, fontSize = 12.5.sp, lineHeight = 21.875.sp), color = if (it.style == ConsoleStyle.Error) Color(0xFFFF8A8A) else if (it.style == ConsoleStyle.Primary || it.style == ConsoleStyle.Ok) tokens.consolePri else tokens.consoleText) }; Text("▌", style = TextStyle(fontFamily = JetBrainsMono, fontSize = 12.5.sp), color = tokens.consolePri) } }; Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 28.dp)) { Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) { Text("${(progress * 100).toInt().coerceIn(0, 100)}%", style = TextStyle(fontFamily = Poppins, fontSize = 34.sp, fontWeight = FontWeight.Medium, lineHeight = 34.sp), color = tokens.text); Text(timeLeftLabel ?: formatTimeLeft(timeLeft, progress), style = TextStyle(fontFamily = Poppins, fontSize = 15.sp), color = tokens.t2) }; if (isRunning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)), color = tokens.pri, trackColor = tokens.hi) else LinearProgressIndicator({ animated }, Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)), tokens.pri, tokens.hi) } } }

@Composable private fun NativeDeskLoadingScreen() {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            NativeDeskLogo(88.dp)
            Spacer(Modifier.height(24.dp))
            Text("Preparing NativeDesk…", style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium), color = Color.White)
        }
    }
}

private fun plainCheck(check: String): String = when (check) {
    "prefix" -> "Some desktop files are missing"
    "storage" -> "Storage is full"
    "setup" -> "Setup is not complete"
    "packages" -> "Some packages need repair"
    "display" -> "The display server is not responding"
    "session" -> "The desktop session is not running"
    "dbus" -> "The desktop message bus is not running"
    "core-components", "window-manager" -> "The window manager or panel stopped"
    "panel" -> "The desktop panel stopped"
    "file-manager" -> "The file manager stopped"
    "audio" -> "Audio is not responding"
    "keyring" -> "The keyring is locked"
    "rendering" -> "Rendering stopped; software mode can help"
    "surface" -> "The display has not drawn a frame yet"
    "crash-loop" -> "The desktop restarted too often"
    else -> "The desktop needs attention"
}

@Composable private fun NativeDeskHomeScreen(
    message: String,
    health: DesktopHealthState,
    storageMessage: String,
    legacyX11Installed: Boolean,
    onOpenDesktop: () -> Unit,
    onOpenTerminal: () -> Unit,
    onQuickShell: () -> Unit,
    onDiagnostics: () -> Unit,
    onOpenSettings: () -> Unit,
    onFixDesktop: () -> Unit,
    onCopyLog: () -> Unit,
    safeMode: Boolean,
    onExitSafeMode: () -> Unit,
) {
    val tokens = if (isSystemInDarkTheme()) DarkTokens else LightTokens
    val dot = when (health.status) {
        DesktopPhase.RUNNING -> Color(0xFF2E7D32)
        DesktopPhase.STARTING, DesktopPhase.DEGRADED, DesktopPhase.STOPPING, DesktopPhase.STOPPED -> Color(0xFFF9A825)
        DesktopPhase.FAILED -> Color(0xFFC62828)
    }
    var showHealthDetails by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(tokens.bg).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        NativeDeskLogo(104.dp)
        Spacer(Modifier.height(28.dp))
        Text("NativeDesk", style = TextStyle(fontFamily = Poppins, fontSize = 34.sp, fontWeight = FontWeight.Medium), color = tokens.text)
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.clickable { showHealthDetails = !showHealthDetails },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
            Text(health.message, Modifier.widthIn(max = 380.dp), style = TextStyle(fontFamily = Poppins, fontSize = 15.sp, lineHeight = 22.sp), color = tokens.t2, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(8.dp))
        Text(message, Modifier.widthIn(max = 416.dp), style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, lineHeight = 20.sp), color = tokens.t2, textAlign = TextAlign.Center)
        if (legacyX11Installed) {
            Spacer(Modifier.height(6.dp))
            Text(
                "An old com.termux.x11 package is installed and ignored.",
                Modifier.widthIn(max = 416.dp),
                style = TextStyle(fontFamily = Poppins, fontSize = 13.sp, lineHeight = 18.sp),
                color = tokens.t2,
                textAlign = TextAlign.Center,
            )
        }
        if (showHealthDetails || health.status == DesktopPhase.FAILED) {
            Spacer(Modifier.height(8.dp))
            Text(
                health.failingCheckTitle?.let(::plainCheck) ?: when (health.status) {
                    DesktopPhase.RUNNING -> "Desktop is healthy"
                    DesktopPhase.DEGRADED -> "Desktop is running"
                    else -> "Desktop needs attention"
                },
                style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                color = tokens.text,
                textAlign = TextAlign.Center,
            )
        }
        if (health.failingCheckTitle != null || health.status == DesktopPhase.FAILED) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onFixDesktop, Modifier.height(48.dp), shape = RoundedCornerShape(24.dp), colors = ButtonDefaults.buttonColors(tokens.card, tokens.text)) { Text("Fix desktop") }
                Button(onCopyLog, Modifier.height(48.dp), shape = RoundedCornerShape(24.dp), colors = ButtonDefaults.buttonColors(tokens.card, tokens.text)) { Text("Copy log") }
            }
        }
        if (safeMode) {
            Spacer(Modifier.height(8.dp))
            Button(onExitSafeMode, Modifier.height(48.dp), shape = RoundedCornerShape(24.dp), colors = ButtonDefaults.buttonColors(tokens.card, tokens.text)) { Text("Exit safe mode") }
        }
        Spacer(Modifier.height(24.dp))
        Column(Modifier.widthIn(max = 416.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onOpenDesktop, Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(32.dp), colors = ButtonDefaults.buttonColors(tokens.pri, tokens.onPri)) { Text("Open desktop", style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium)) }
            Button(onOpenTerminal, Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(32.dp), colors = ButtonDefaults.buttonColors(tokens.card, tokens.text)) { Text("Open terminal", style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium)) }
            TextButton(onQuickShell) { Text("Quick shell", style = TextStyle(fontFamily = Poppins, fontSize = 14.sp), color = tokens.t2) }
            Button(onDiagnostics, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp), colors = ButtonDefaults.buttonColors(tokens.card, tokens.text)) { Text("Diagnostics", style = TextStyle(fontFamily = Poppins, fontSize = 15.sp, fontWeight = FontWeight.Medium)) }
            Button(onOpenSettings, Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(32.dp), colors = ButtonDefaults.buttonColors(tokens.card, tokens.text)) { Text("Settings", style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium)) }
        }
        Spacer(Modifier.height(16.dp))
        Text(storageMessage, style = TextStyle(fontFamily = Poppins, fontSize = 13.sp), color = tokens.t2, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text("Tip: inside the desktop, open Kitty for a terminal.", style = TextStyle(fontFamily = Poppins, fontSize = 14.sp), color = tokens.t2, textAlign = TextAlign.Center)
    }
}

@Composable private fun NativeDeskDiagnosticsScreen(
    diagnostics: Diagnostics,
    health: DesktopHealthState,
    onBack: () -> Unit,
    onCopy: () -> Unit,
) {
    val tokens = if (isSystemInDarkTheme()) DarkTokens else LightTokens
    Column(
        Modifier.fillMaxSize().background(tokens.bg).padding(20.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Diagnostics", style = TextStyle(fontFamily = Poppins, fontSize = 30.sp, fontWeight = FontWeight.Medium), color = tokens.text)
        Spacer(Modifier.height(16.dp))
        Text(formatDiagnostics(diagnostics, health), style = TextStyle(fontFamily = JetBrainsMono, fontSize = 12.sp, lineHeight = 20.sp), color = tokens.text)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onCopy, shape = RoundedCornerShape(24.dp), colors = ButtonDefaults.buttonColors(tokens.pri, tokens.onPri)) { Text("Copy diagnostics") }
            TextButton(onBack) { Text("Back", color = tokens.t2) }
        }
    }
}

private fun formatDiagnostics(diagnostics: Diagnostics, health: DesktopHealthState): String = buildString {
    appendLine("NativeDesk diagnostics")
    appendLine("phase=${health.status.key}")
    appendLine("message=${health.message}")
    appendLine("failingCheck=${health.failingCheck ?: "none"}")
    appendLine("appCpuMs=${diagnostics.appCpuMs}")
    appendLine("desktopCpuMs=${diagnostics.desktopCpuMs}")
    appendLine("batteryTemperatureC=${diagnostics.batteryTemperatureC}")
    appendLine("thermalStatus=${diagnostics.thermalStatus}")
    appendLine("frameRate=${diagnostics.frameRate}")
    appendLine("inputToFrameP50Ms=${"%.2f".format(diagnostics.inputToFrameP50Ms)}")
    appendLine("inputToFrameP95Ms=${"%.2f".format(diagnostics.inputToFrameP95Ms)}")
    appendLine("inputToCursorP50Ms=${"%.2f".format(diagnostics.inputToCursorP50Ms)}")
    appendLine("inputToCursorP95Ms=${"%.2f".format(diagnostics.inputToCursorP95Ms)}")
    appendLine("latencySamples=${diagnostics.latencySamples}")
    appendLine("cursorPath=${diagnostics.cursorPath}")
    appendLine("failingCheckDetail=${diagnostics.failingCheck ?: "none"}")
    appendLine("lastRepairRung=${diagnostics.repairRung}")
    appendLine("safeMode=${diagnostics.safeMode}")
    if (diagnostics.sessionLogTail.isNotBlank()) appendLine("session.log.tail:\n${diagnostics.sessionLogTail}")
    diagnostics.timings.forEach { (key, value) -> appendLine("timing.$key=${value}ms") }
}

@Composable private fun NativeDeskSetupFailedScreen(
    onResume: () -> Unit,
    onStartOver: () -> Unit,
    onOpenTerminal: () -> Unit,
) {
    val tokens = if (isSystemInDarkTheme()) DarkTokens else LightTokens
    Column(
        Modifier.fillMaxSize().background(tokens.bg).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NativeDeskLogo(88.dp)
        Spacer(Modifier.height(24.dp))
        Text("Setup needs another try", style = TextStyle(fontFamily = Poppins, fontSize = 28.sp, fontWeight = FontWeight.Medium), color = tokens.text)
        Spacer(Modifier.height(10.dp))
        Text(
            "Your files are safe. Resume from the failed step, start over, or open a terminal to inspect the setup log.",
            style = TextStyle(fontFamily = Poppins, fontSize = 15.sp, lineHeight = 22.sp),
            color = tokens.t2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Button(onResume, Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(30.dp), colors = ButtonDefaults.buttonColors(tokens.pri, tokens.onPri)) { Text("Resume setup") }
        Spacer(Modifier.height(10.dp))
        Button(onStartOver, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(28.dp), colors = ButtonDefaults.buttonColors(tokens.card, tokens.text)) { Text("Start over") }
        Spacer(Modifier.height(10.dp))
        Button(onOpenTerminal, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(28.dp), colors = ButtonDefaults.buttonColors(tokens.card, tokens.text)) { Text("Open terminal") }
    }
}

@Composable private fun NativeDeskPreparingScreen(message: String) {
    val tokens = if (isSystemInDarkTheme()) DarkTokens else LightTokens
    Box(Modifier.fillMaxSize().background(tokens.bg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            NativeDeskLogo(88.dp)
            Spacer(Modifier.height(24.dp))
            Text("Getting your desktop ready…", style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.Medium), color = tokens.text)
            Spacer(Modifier.height(8.dp))
            Text(message, Modifier.widthIn(max = 360.dp), style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, lineHeight = 20.sp), color = tokens.t2, textAlign = TextAlign.Center)
        }
    }
}

@Composable private fun NativeDeskLogo(size: Dp) { Image(painterResource(R.drawable.ic_nativedesk), null, Modifier.size(size).clip(RoundedCornerShape(size * 0.4f)), contentScale = ContentScale.Fit) }
private fun formatTimeLeft(seconds: Int, progress: Float): String { if (progress <= 0f) return "Starting…"; if (progress >= 1f) return "Done"; return when { seconds >= 90 -> "About ${kotlin.math.round(seconds / 60f).toInt()} min left"; seconds >= 15 -> "About ${kotlin.math.round(seconds / 10f).toInt() * 10} sec left"; else -> "Almost done" } }

private fun memoryMb(context: Context): Long { val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager; val info = ActivityManager.MemoryInfo(); manager.getMemoryInfo(info); return info.totalMem / (1024L * 1024L) }

private fun recommendations(context: Context): Recommendations {
    val ram = memoryMb(context).toInt(); val cores = Runtime.getRuntime().availableProcessors(); val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(); val sdk = Build.VERSION.SDK_INT
    val hardware = listOfNotNull(Build.HARDWARE, Build.BOARD, Build.MANUFACTURER, Build.MODEL, if (sdk >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else null, if (sdk >= Build.VERSION_CODES.S) Build.SOC_MODEL else null).joinToString(" ").lowercase()
    val profile = GraphicsProfiles.detect(hardware, ram)
    val gpu = profile?.gpu ?: when { hardware.contains("adreno") || hardware.contains("qualcomm") || hardware.contains("qcom") || hardware.contains("snapdragon") -> "adreno"; hardware.contains("powervr") || hardware.contains("mt6765") || hardware.contains("mt676") || hardware.contains("mt6763") -> "others"; hardware.contains("mali") || hardware.contains("exynos-mali") -> "mali"; hardware.contains("xclipse") -> "xclipse"; else -> "others" }
    val rendering = profile?.rendering ?: if (ram < 3000) "software" else "auto"; val renderer = profile?.renderer ?: when (gpu) { "adreno" -> "zink"; "mali", "xclipse" -> "virgl_angle"; else -> if (ram >= 3000) "virgl_angle" else "skip" }; val desktop = when { ram < 2000 || cores <= 2 -> "openbox"; ram < 3500 -> "xfce"; gpu == "adreno" && ram >= 6000 -> "plasma"; ram >= 6000 && cores >= 6 -> "cinnamon"; ram >= 4000 -> "xfce"; else -> "lxqt" }; val browser = if (ram < 3000) "firefox" else "zen-browser"; val communication = if (ram >= 3000) "vesktop" else "discordo"; val editor = if (ram >= 3000) "code-oss" else "neovim"; val shell = if (ram >= 2500) "zsh-pure" else "termux-default"; val reason = "Based on ${ram} MB RAM, $cores CPU cores, $abi ABI, Android SDK $sdk, and GPU hints: $gpu." + (profile?.let { " ${it.notes}" } ?: " Runtime checks choose a tested backend with safe fallback."); return Recommendations(desktop, browser, communication, editor, shell, rendering, renderer, gpu, reason, ram, cores)
}

// First-boot desktop welcome is installed by provisioning; this marker is checked by it.
private val welcomeMarkerName = ".nativedesk-welcome-shown"
