package fpa.ui.theme

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

enum class ThemeMode(val label: String, val summary: String) {
    System("跟随系统", "自动跟随系统的浅色 / 深色外观"),
    Light("浅色", "始终使用浅色外观"),
    Dark("深色", "始终使用深色外观")
}

data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = false
)

/** 持久化外观设置。 */
class ThemePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("fpa_ui", Context.MODE_PRIVATE)

    fun load(): ThemeSettings {
        val modeName = prefs.getString(KEY_MODE, ThemeMode.System.name) ?: ThemeMode.System.name
        val mode = ThemeMode.entries.firstOrNull { it.name == modeName } ?: ThemeMode.System
        return ThemeSettings(mode = mode, dynamicColor = prefs.getBoolean(KEY_DYNAMIC, false))
    }

    fun save(settings: ThemeSettings) {
        prefs.edit()
            .putString(KEY_MODE, settings.mode.name)
            .putBoolean(KEY_DYNAMIC, settings.dynamicColor)
            .apply()
    }

    private companion object {
        const val KEY_MODE = "theme_mode"
        const val KEY_DYNAMIC = "dynamic_color"
    }
}

/** FPA 的 Miuix 主题，支持浅色 / 深色 / 跟随系统以及 Monet 动态取色。 */
@Composable
fun FpaTheme(settings: ThemeSettings, content: @Composable () -> Unit) {
    val controller = remember(settings) {
        val mode = when {
            settings.dynamicColor -> when (settings.mode) {
                ThemeMode.System -> ColorSchemeMode.MonetSystem
                ThemeMode.Light -> ColorSchemeMode.MonetLight
                ThemeMode.Dark -> ColorSchemeMode.MonetDark
            }
            else -> when (settings.mode) {
                ThemeMode.System -> ColorSchemeMode.System
                ThemeMode.Light -> ColorSchemeMode.Light
                ThemeMode.Dark -> ColorSchemeMode.Dark
            }
        }
        ThemeController(
            colorSchemeMode = mode,
            // 为 Monet 模式提供种子色（FPA 蓝），未提供时回退到系统动态取色
            keyColor = if (settings.dynamicColor) Color(0xFF2F7BFF) else null,
            colorSpec = ThemeColorSpec.Spec2025,
            paletteStyle = ThemePaletteStyle.TonalSpot
        )
    }

    val isDark = when (settings.mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }
    MiuixTheme(controller = controller, content = content)
}
