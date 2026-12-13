package com.termux.app

import android.content.Context
import android.os.Build
import com.termux.shared.android.PermissionUtils

/**
 * One-time battery guidance. Android 12+ phantom-process limits are separate
 * from the standard battery optimization list, so the UI explains both once.
 */
object BatteryGuidance {
    private const val PREFS = "nativedesk-guidance"
    private const val KEY_BATTERY_REQUESTED = "battery_requested"
    private const val KEY_PHANTOM_SHOWN = "phantom_shown"

    fun requestOnce(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_BATTERY_REQUESTED, false)) return
        prefs.edit().putBoolean(KEY_BATTERY_REQUESTED, true).apply()
        try {
            PermissionUtils.requestDisableBatteryOptimizations(context)
        } catch (_: Throwable) {
        }
    }

    fun shouldShowPhantomGuide(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PHANTOM_SHOWN, false)
    }

    fun markPhantomGuideShown(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PHANTOM_SHOWN, true).apply()
    }
}
