package `fun`.fpa.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * FPA 的 Miuix（HyperOS 风格）主题。
 *
 * 把用户选的两件事映射成 Miuix 的配色模式：
 * - 主题模式：跟随系统 / 浅色 / 深色；
 * - Monet 动态取色：开启时走 `Monet*` 模式，由系统壁纸取色（Android 12+），
 *   关闭时走内置的 HyperOS 深浅色板。
 */
@Composable
fun FpaTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorSchemeMode = when (mode) {
        ThemeMode.SYSTEM -> if (dynamicColor) ColorSchemeMode.MonetSystem else ColorSchemeMode.System
        ThemeMode.LIGHT -> if (dynamicColor) ColorSchemeMode.MonetLight else ColorSchemeMode.Light
        ThemeMode.DARK -> if (dynamicColor) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark
    }
    // 模式变化时重建 controller，配色随设置立即生效，无需重启 Activity。
    val controller = remember(colorSchemeMode) { ThemeController(colorSchemeMode) }
    MiuixTheme(controller = controller, content = content)
}