package fpa.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/** 解析当前设置下的深浅色状态，供底栏、预览与系统栏图标使用。 */
fun ThemeSettings.isDarkTheme(systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.System -> systemDark
    ThemeMode.Light -> false
    ThemeMode.Dark -> true
}

/** FPA 的 Miuix 主题，支持浅色 / 深色 / 跟随系统以及按强调色生成的 Monet 配色。 */
@Composable
fun FpaTheme(settings: ThemeSettings, content: @Composable () -> Unit) {
    val controller = remember(settings.mode, settings.dynamicColor, settings.accent, settings.customAccentArgb) {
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
            // 强调色作为 Monet 种子色；未开启动态配色时沿用 Miuix 默认配色
            keyColor = if (settings.dynamicColor) settings.accentColor else null,
            colorSpec = ThemeColorSpec.Spec2025,
            paletteStyle = ThemePaletteStyle.TonalSpot
        )
    }

    val isDark = settings.isDarkTheme(isSystemInDarkTheme())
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
