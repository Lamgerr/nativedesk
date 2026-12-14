package com.termux.app

import com.termux.x11.R as LorieR
import com.termux.x11.utils.TermuxX11ExtraKeys

enum class PreferenceSection(val title: String) {
    DISPLAY("Display"),
    POINTER("Pointer and input"),
    STYLUS("Stylus"),
    KEYBOARD("Keyboard and IME"),
    GESTURES("Gestures and actions"),
    NOTIFICATION("Notifications"),
    SECONDARY("Secondary displays"),
    TERMUX("Termux"),
    OTHER("Other"),
}

enum class PreferenceKind { BOOLEAN, INT, STRING, LIST, ACTION, INFO }

/** One row rendered by NativeDeskX11SettingsScreen. */
data class PreferenceSpec(
    val key: String,
    val section: PreferenceSection,
    val kind: PreferenceKind,
    val defaultValue: Any? = null,
    val entriesRes: Int = 0,
    val valuesRes: Int = 0,
    val min: Int = 0,
    val max: Int = 0,
    val step: Int = 1,
    val hiddenInXml: Boolean = false,
    val title: String? = null,
)

/**
 * Single source of truth for the Compose X11 settings screen.
 *
 * Keys are exactly the strings in lorie/src/main/res/xml/preferences.xml and
 * lorie/src/main/java/com/termux/x11/LoriePreferences.java (PrefsProto). Do not
 * rename them: TouchInputHandler and the renderer read them by string.
 *
 * Intentionally hidden in the legacy XML (kept here so parity is explicit):
 * touchMode is locked to trackpad, while the remaining hidden keys are either
 * internal state or were promoted to the redesigned Compose screen.
 */
object PreferenceRegistry {
    val all: List<PreferenceSpec> = listOf(
        // Display
        list("displayResolutionMode", PreferenceSection.DISPLAY, "native", LorieR.array.displayResolutionVariants, LorieR.array.displayResolutionVariants),
        int("displayScale", PreferenceSection.DISPLAY, 100, 30, 300, 10),
        list("displayResolutionExact", PreferenceSection.DISPLAY, "1280x1024", LorieR.array.displayResolution, LorieR.array.displayResolution),
        string("displayResolutionCustom", PreferenceSection.DISPLAY, "1280x1024"),
        list("displayFilteringMode", PreferenceSection.DISPLAY, "bilinear", LorieR.array.displayFilteringVariants, LorieR.array.displayFilteringVariants),
        bool("adjustResolution", PreferenceSection.DISPLAY, false),
        bool("displayStretch", PreferenceSection.DISPLAY, false),
        bool("Reseed", PreferenceSection.DISPLAY, false),
        bool("PIP", PreferenceSection.DISPLAY, false),
        bool("fullscreen", PreferenceSection.DISPLAY, true, hidden = true),
        list("forceOrientation", PreferenceSection.DISPLAY, "landscape", LorieR.array.forceOrientationVariants, LorieR.array.forceOrientationVariants, hidden = true),
        bool("hideCutout", PreferenceSection.DISPLAY, true, hidden = true),
        list("screenIdleTimeout", PreferenceSection.DISPLAY, "system", LorieR.array.screenIdleTimeoutEntries, LorieR.array.screenIdleTimeoutValues),

        // Pointer and input
        list("touchMode", PreferenceSection.POINTER, "1", LorieR.array.touchscreenInputModesEntries, LorieR.array.touchscreenInputModesValues, hidden = true),
        bool("scaleTouchpad", PreferenceSection.POINTER, true),
        bool("pointerCapture", PreferenceSection.POINTER, false),
        list("transformCapturedPointer", PreferenceSection.POINTER, "no", LorieR.array.transformCapturedPointerEntries, LorieR.array.transformCapturedPointerValues),
        int("capturedPointerSpeedFactor", PreferenceSection.POINTER, 120, 1, 300),
        int("trackpadPointerSpeed", PreferenceSection.POINTER, 140, 50, 300, 5),
        bool("invertScrolling", PreferenceSection.POINTER, false),
        bool("ignoreGamepadEvents", PreferenceSection.POINTER, false),
        bool("zoomFollowsCursor", PreferenceSection.POINTER, true),
        bool("cursorOverlay", PreferenceSection.POINTER, true),
        bool("showMouseHelper", PreferenceSection.POINTER, false),

        // Stylus
        bool("showStylusClickOverride", PreferenceSection.STYLUS, false),
        bool("stylusIsMouse", PreferenceSection.STYLUS, false),
        bool("stylusButtonContactModifierMode", PreferenceSection.STYLUS, false),

        // Keyboard, IME and the virtual key bar
        bool("onscreenKeyboard", PreferenceSection.KEYBOARD, false),
        bool("showAdditionalKbd", PreferenceSection.KEYBOARD, false, hidden = true),
        bool("additionalKbdVisible", PreferenceSection.KEYBOARD, false, hidden = true),
        bool("showIMEWhileExternalConnected", PreferenceSection.KEYBOARD, true, hidden = true),
        bool("preferScancodes", PreferenceSection.KEYBOARD, false),
        bool("hardwareKbdScancodesWorkaround", PreferenceSection.KEYBOARD, true),
        bool("dexMetaKeyCapture", PreferenceSection.KEYBOARD, false),
        action("enableAccessibilityService", PreferenceSection.KEYBOARD),
        bool("enableAccessibilityServiceAutomatically", PreferenceSection.KEYBOARD, false),
        bool("pauseKeyInterceptingWithEsc", PreferenceSection.KEYBOARD, false),
        bool("filterOutWinkey", PreferenceSection.KEYBOARD, false),
        bool("enforceCharBasedInput", PreferenceSection.KEYBOARD, true, hidden = true),
        bool("adjustHeightForEK", PreferenceSection.KEYBOARD, true),
        bool("useTermuxEKBarBehaviour", PreferenceSection.KEYBOARD, true),
        list("ekbarPosition", PreferenceSection.KEYBOARD, "bottom", LorieR.array.ekbarPositionValues, LorieR.array.ekbarPositionValues),
        bool("ekbarPositionIgnoreOrientation", PreferenceSection.KEYBOARD, false),
        int("opacityEKBar", PreferenceSection.KEYBOARD, 100, 1, 100),
        string("extra_keys_config", PreferenceSection.KEYBOARD, TermuxX11ExtraKeys.DEFAULT_IVALUE_EXTRA_KEYS),

        // Gestures and actions
        list("swipeUpAction", PreferenceSection.GESTURES, "no action", LorieR.array.userActionsValues, LorieR.array.userActionsValues),
        list("swipeDownAction", PreferenceSection.GESTURES, "toggle soft keyboard", LorieR.array.userActionsValues, LorieR.array.userActionsValues),
        list("volumeUpAction", PreferenceSection.GESTURES, "no action", LorieR.array.userActionsVolumeUpValues, LorieR.array.userActionsVolumeUpValues),
        list("volumeDownAction", PreferenceSection.GESTURES, "no action", LorieR.array.userActionsVolumeDownValues, LorieR.array.userActionsVolumeDownValues),
        list("backButtonAction", PreferenceSection.GESTURES, "toggle soft keyboard", LorieR.array.userActionsValues, LorieR.array.userActionsValues),
        list("mediaKeysAction", PreferenceSection.GESTURES, "no action", LorieR.array.userActionsMediaKeyValues, LorieR.array.userActionsMediaKeyValues),
        action("configureResponseToUserActions", PreferenceSection.GESTURES),

        // Notification actions
        list("notificationTapAction", PreferenceSection.NOTIFICATION, "open preferences", LorieR.array.userActionsValues, LorieR.array.userActionsValues),
        list("notificationButton0Action", PreferenceSection.NOTIFICATION, "open preferences", LorieR.array.userActionsValues, LorieR.array.userActionsValues),
        list("notificationButton1Action", PreferenceSection.NOTIFICATION, "exit", LorieR.array.userActionsValues, LorieR.array.userActionsValues),
        action("requestNotificationPermission", PreferenceSection.NOTIFICATION),

        // Secondary displays
        bool("storeSecondaryDisplayPreferencesSeparately", PreferenceSection.SECONDARY, false),

        // Other / merged Termux entry points
        bool("clipboardEnable", PreferenceSection.OTHER, true),
        action("termux_settings", PreferenceSection.TERMUX, title = "Termux app settings"),
        action("termux_properties", PreferenceSection.TERMUX, title = "Edit termux.properties"),
        action("termux_mirror", PreferenceSection.TERMUX, title = "Change package mirror"),
        info("version", PreferenceSection.TERMUX, title = "Version"),
    )

    val byKey: Map<String, PreferenceSpec> = all.associateBy { it.key }

    fun forSection(section: PreferenceSection): List<PreferenceSpec> =
        all.filter { it.section == section && it.kind != PreferenceKind.INFO }

    private fun bool(key: String, section: PreferenceSection, value: Boolean, hidden: Boolean = false) =
        PreferenceSpec(key, section, PreferenceKind.BOOLEAN, value, hiddenInXml = hidden)

    private fun int(key: String, section: PreferenceSection, value: Int, min: Int, max: Int, step: Int = 1) =
        PreferenceSpec(key, section, PreferenceKind.INT, value, min = min, max = max, step = step)

    private fun string(key: String, section: PreferenceSection, value: String) =
        PreferenceSpec(key, section, PreferenceKind.STRING, value)

    private fun list(key: String, section: PreferenceSection, value: String, entries: Int, values: Int, hidden: Boolean = false) =
        PreferenceSpec(key, section, PreferenceKind.LIST, value, entries, values, hiddenInXml = hidden)

    private fun action(key: String, section: PreferenceSection, title: String? = null) =
        PreferenceSpec(key, section, PreferenceKind.ACTION, title = title)

    private fun info(key: String, section: PreferenceSection, title: String? = null) =
        PreferenceSpec(key, section, PreferenceKind.INFO, title = title)
}
