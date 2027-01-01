package com.sharenote.app

import android.annotation.TargetApi
import android.content.Context
import android.content.res.Configuration
import android.os.Build

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "System"),
    AMOLED("amoled", "AMOLED"),
    DARK("dark", "Dark"),
    LIGHT("light", "Light");

    companion object {
        fun fromKey(key: String?): ThemeMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class AppLockMode(val key: String, val label: String) {
    OFF("off", "Off"),
    BIOMETRIC("biometric", "Fingerprint / Phone PIN"),
    PASSCODE("passcode", "Access Code");

    companion object {
        fun fromKey(key: String?): AppLockMode =
            entries.firstOrNull { it.key == key } ?: OFF
    }
}

enum class NoteDisplayMode(val key: String, val label: String) {
    PREVIEW("preview", "Title + Preview"),
    COMPACT("compact", "Title Only (2-line fallback)"),
    FULL("full", "Full Notes");

    companion object {
        fun fromKey(key: String?): NoteDisplayMode =
            entries.firstOrNull { it.key == key } ?: PREVIEW
    }
}

object AppSettings {
    private const val PREFS_NAME = "sharenote_prefs"
    private const val KEY_LOCK_MODE = "app_lock_mode"
    private const val KEY_DISPLAY_MODE = "note_display_mode"

    fun getLockMode(context: Context): AppLockMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LOCK_MODE, AppLockMode.OFF.key)
        return AppLockMode.fromKey(raw)
    }

    fun setLockMode(context: Context, mode: AppLockMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LOCK_MODE, mode.key)
            .apply()
    }

    fun getDisplayMode(context: Context): NoteDisplayMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DISPLAY_MODE, NoteDisplayMode.PREVIEW.key)
        return NoteDisplayMode.fromKey(raw)
    }

    fun setDisplayMode(context: Context, mode: NoteDisplayMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISPLAY_MODE, mode.key)
            .apply()
    }
}

data class ThemePalette(
    val isDark: Boolean,
    val bg: Int,
    val surface: Int,
    val surfaceAlt: Int,
    val text: Int,
    val muted: Int,
    val border: Int,
    val accent: Int,
    val onAccent: Int,
    val link: Int,
    val ok: Int,
    val okBg: Int,
    val danger: Int,
    val dangerBg: Int,
)

object ThemeEngine {
    private const val PREFS_NAME = "sharenote_prefs"
    private const val KEY_THEME_MODE = "theme_mode"

    fun getMode(context: Context): ThemeMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME_MODE, ThemeMode.SYSTEM.key)
        return ThemeMode.fromKey(raw)
    }

    fun setMode(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, mode.key)
            .apply()
    }

    fun resolve(context: Context): ThemePalette {
        return when (getMode(context)) {
            ThemeMode.AMOLED -> amoledPalette()
            ThemeMode.DARK -> fallbackPalette(isDark = true)
            ThemeMode.LIGHT -> fallbackPalette(isDark = false)
            ThemeMode.SYSTEM -> {
                val nightMask =
                    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                val isDark = nightMask == Configuration.UI_MODE_NIGHT_YES
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        resolveDynamic(context, isDark)
                    } catch (_: Exception) {
                        fallbackPalette(isDark)
                    }
                } else {
                    fallbackPalette(isDark)
                }
            }
        }
    }

    @TargetApi(Build.VERSION_CODES.S)
    private fun resolveDynamic(context: Context, isDark: Boolean): ThemePalette {
        return if (isDark) {
            ThemePalette(
                isDark = true,
                bg = context.getColor(android.R.color.system_neutral1_900),
                surface = context.getColor(android.R.color.system_neutral1_800),
                surfaceAlt = context.getColor(android.R.color.system_neutral2_800),
                text = context.getColor(android.R.color.system_neutral1_50),
                muted = context.getColor(android.R.color.system_neutral2_300),
                border = context.getColor(android.R.color.system_neutral2_700),
                accent = context.getColor(android.R.color.system_accent1_200),
                onAccent = context.getColor(android.R.color.system_accent1_900),
                link = context.getColor(android.R.color.system_accent1_200),
                ok = 0xFF4ADE80.toInt(),
                okBg = 0x224ADE80,
                danger = 0xFFF87171.toInt(),
                dangerBg = 0x24F87171,
            )
        } else {
            ThemePalette(
                isDark = false,
                bg = context.getColor(android.R.color.system_neutral1_50),
                surface = context.getColor(android.R.color.system_neutral1_0),
                surfaceAlt = context.getColor(android.R.color.system_neutral2_100),
                text = context.getColor(android.R.color.system_neutral1_900),
                muted = context.getColor(android.R.color.system_neutral2_600),
                border = context.getColor(android.R.color.system_neutral2_200),
                accent = context.getColor(android.R.color.system_accent1_600),
                onAccent = context.getColor(android.R.color.system_neutral1_0),
                link = context.getColor(android.R.color.system_accent1_700),
                ok = 0xFF16A34A.toInt(),
                okBg = 0x1A16A34A,
                danger = 0xFFDC2626.toInt(),
                dangerBg = 0x1ADC2626,
            )
        }
    }

    private fun amoledPalette(): ThemePalette = ThemePalette(
        isDark = true,
        bg = 0xFF000000.toInt(),
        surface = 0xFF0A0A0C.toInt(),
        surfaceAlt = 0xFF16161B.toInt(),
        text = 0xFFFAFAFA.toInt(),
        muted = 0xFF9CA3AF.toInt(),
        border = 0xFF202026.toInt(),
        accent = 0xFFFAFAFA.toInt(),
        onAccent = 0xFF000000.toInt(),
        link = 0xFF60A5FA.toInt(),
        ok = 0xFF4ADE80.toInt(),
        okBg = 0x224ADE80,
        danger = 0xFFF87171.toInt(),
        dangerBg = 0x24F87171,
    )

    private fun fallbackPalette(isDark: Boolean): ThemePalette {
        return if (isDark) {
            ThemePalette(
                isDark = true,
                bg = 0xFF09090B.toInt(),
                surface = 0xFF121215.toInt(),
                surfaceAlt = 0xFF1C1C21.toInt(),
                text = 0xFFFAFAFA.toInt(),
                muted = 0xFF94A3B8.toInt(),
                border = 0xFF27272A.toInt(),
                accent = 0xFFFAFAFA.toInt(),
                onAccent = 0xFF09090B.toInt(),
                link = 0xFF60A5FA.toInt(),
                ok = 0xFF4ADE80.toInt(),
                okBg = 0x224ADE80,
                danger = 0xFFF87171.toInt(),
                dangerBg = 0x24F87171,
            )
        } else {
            ThemePalette(
                isDark = false,
                bg = 0xFFF6F7F9.toInt(),
                surface = 0xFFFFFFFF.toInt(),
                surfaceAlt = 0xFFF1F3F6.toInt(),
                text = 0xFF111113.toInt(),
                muted = 0xFF71717A.toInt(),
                border = 0xFFE4E4E7.toInt(),
                accent = 0xFF18181B.toInt(),
                onAccent = 0xFFFFFFFF.toInt(),
                link = 0xFF2563EB.toInt(),
                ok = 0xFF16A34A.toInt(),
                okBg = 0x1A16A34A,
                danger = 0xFFDC2626.toInt(),
                dangerBg = 0x1ADC2626,
            )
        }
    }
}
