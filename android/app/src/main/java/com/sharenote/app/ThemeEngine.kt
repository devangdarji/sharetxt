package com.sharenote.app

import android.annotation.TargetApi
import android.content.Context
import android.content.res.Configuration
import android.os.Build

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
    fun resolve(context: Context): ThemePalette {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isDark = nightMask == Configuration.UI_MODE_NIGHT_YES

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                resolveDynamic(context, isDark)
            } catch (_: Exception) {
                resolveFallback(isDark)
            }
        } else {
            resolveFallback(isDark)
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

    private fun resolveFallback(isDark: Boolean): ThemePalette {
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
