package com.iqoo.lensdot

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

object Prefs {
    private const val PREF_NAME = "quick_lens_dot_prefs"

    const val KEY_DOT_ENABLED = "dot_enabled"
    const val KEY_DOT_SIZE_DP = "dot_size_dp"
    const val KEY_DOT_OPACITY = "dot_opacity"
    const val KEY_DOT_SIDE_RIGHT = "dot_side_right"
    const val KEY_DOT_Y_FRACTION = "dot_y_fraction"
    const val KEY_PRIMARY_ACTION = "primary_action"
    const val KEY_LONG_PRESS_ALT_MODE = "long_press_alt_mode"
    const val KEY_DEFAULT_TARGET_LANG = "default_target_lang"

    const val DEFAULT_DOT_SIZE_DP = 16
    const val MIN_DOT_SIZE_DP = 8
    const val MAX_DOT_SIZE_DP = 24

    const val DEFAULT_DOT_OPACITY = 0.80f
    const val MIN_DOT_OPACITY = 0.18f
    const val MAX_DOT_OPACITY = 0.90f

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isDotEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DOT_ENABLED, true)

    fun setDotEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DOT_ENABLED, enabled).apply()
    }

    fun getDotSizeDp(context: Context): Int =
        prefs(context).getInt(KEY_DOT_SIZE_DP, DEFAULT_DOT_SIZE_DP)
            .coerceIn(MIN_DOT_SIZE_DP, MAX_DOT_SIZE_DP)

    fun setDotSizeDp(context: Context, sizeDp: Int) {
        prefs(context).edit()
            .putInt(KEY_DOT_SIZE_DP, sizeDp.coerceIn(MIN_DOT_SIZE_DP, MAX_DOT_SIZE_DP))
            .apply()
    }

    fun getDotOpacity(context: Context): Float =
        prefs(context).getFloat(KEY_DOT_OPACITY, DEFAULT_DOT_OPACITY)
            .coerceIn(MIN_DOT_OPACITY, MAX_DOT_OPACITY)

    fun setDotOpacity(context: Context, opacity: Float) {
        prefs(context).edit()
            .putFloat(KEY_DOT_OPACITY, opacity.coerceIn(MIN_DOT_OPACITY, MAX_DOT_OPACITY))
            .apply()
    }

    fun isDotSideRight(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DOT_SIDE_RIGHT, true)

    fun setDotSideRight(context: Context, right: Boolean) {
        prefs(context).edit().putBoolean(KEY_DOT_SIDE_RIGHT, right).apply()
    }

    fun getDotYFraction(context: Context): Float =
        prefs(context).getFloat(KEY_DOT_Y_FRACTION, 1f / 3f).coerceIn(0.08f, 0.88f)

    fun setDotYFraction(context: Context, fraction: Float) {
        prefs(context).edit().putFloat(KEY_DOT_Y_FRACTION, fraction.coerceIn(0.10f, 0.88f)).apply()
    }

    fun getPrimaryAction(context: Context): ActionMode =
        ActionMode.fromKey(prefs(context).getString(KEY_PRIMARY_ACTION, ActionMode.GOOGLE_LENS.key))

    fun setPrimaryAction(context: Context, action: ActionMode) {
        prefs(context).edit().putString(KEY_PRIMARY_ACTION, action.key).apply()
    }

    fun isLongPressAltModeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LONG_PRESS_ALT_MODE, true)

    fun setLongPressAltModeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LONG_PRESS_ALT_MODE, enabled).apply()
    }

    fun getDefaultTargetLang(context: Context): LangMode {
        val code = prefs(context).getString(KEY_DEFAULT_TARGET_LANG, LangMode.BN.code)
        return if (code == LangMode.EN.code) LangMode.EN else LangMode.BN
    }

    fun setDefaultTargetLang(context: Context, lang: LangMode) {
        val safeCode = if (lang == LangMode.EN) LangMode.EN.code else LangMode.BN.code
        prefs(context).edit().putString(KEY_DEFAULT_TARGET_LANG, safeCode).apply()
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        if (QuickAccessibilityService.isRunning()) return true
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false
        val expectedPackage = context.packageName
        val enabledList = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        if (enabledList.any { it.resolveInfo?.serviceInfo?.packageName == expectedPackage }) {
            return true
        }
        val raw = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return raw.contains("$expectedPackage/")
    }

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isDefaultAssistant(context: Context): Boolean {
        val raw = Settings.Secure.getString(context.contentResolver, "assistant") ?: return false
        return raw.startsWith("${context.packageName}/") || raw.contains(context.packageName)
    }
}
