package fpa.ui.theme

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 主题模式。 */
enum class ThemeMode(val label: String, val summary: String) {
    System("跟随系统", "自动跟随系统的浅色 / 深色外观"),
    Light("浅色", "始终使用浅色外观"),
    Dark("深色", "始终使用深色外观")
}

/** 强调色预设，用于底栏高亮、选中标记与强调元素。 */
enum class AccentPreset(val label: String, val color: Color) {
    Blue("FPA 蓝", Color(0xFF2F7BFF)),
    Violet("堇紫", Color(0xFF7C5CFF)),
    Teal("青碧", Color(0xFF0FA3A3)),
    Green("森绿", Color(0xFF2E9E58)),
    Amber("琥珀", Color(0xFFDE8A00)),
    Rose("玫红", Color(0xFFDD4762))
}

/** 液态玻璃底栏的强度档位：模糊半径、折射强度与表面不透明度。 */
enum class GlassIntensity(
    val label: String,
    val summary: String,
    val blurDp: Float,
    val lensDp: Float,
    val surfaceAlpha: Float
) {
    Subtle("轻", "更通透，模糊与折射较弱", 4f, 14f, 0.34f),
    Standard("标准", "默认观感", 8f, 24f, 0.55f),
    Bold("强", "磨砂更实，折射更明显", 14f, 36f, 0.72f)
}

/** 界面密度：影响列表纵向间距与左右留白。 */
enum class DensityLevel(
    val label: String,
    val summary: String,
    val gapDp: Int,
    val horizontalDp: Int,
    val listGapDp: Int
) {
    Compact("紧凑", "一屏显示更多内容", 10, 12, 8),
    Standard("标准", "默认间距", 14, 16, 10),
    Relaxed("舒适", "更宽松的留白", 18, 20, 14)
}

/** 全部外观设置，持久化在 SharedPreferences。 */
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = false,
    val accent: AccentPreset = AccentPreset.Blue,
    val glass: GlassIntensity = GlassIntensity.Standard,
    val density: DensityLevel = DensityLevel.Standard,
    val showTabLabels: Boolean = true,
    val haptics: Boolean = true
)

/** 页面内可用的间距集合，由 MainScreen 按密度注入，各页面不再写死数值。 */
data class UiSpacing(val gap: Dp, val horizontal: Dp, val listGap: Dp)

val LocalAccentColor = staticCompositionLocalOf { AccentPreset.Blue.color }

val LocalUiSpacing = staticCompositionLocalOf { UiSpacing(gap = 14.dp, horizontal = 16.dp, listGap = 10.dp) }

/** 持久化外观设置。 */
class ThemePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("fpa_ui", Context.MODE_PRIVATE)

    fun load(): ThemeSettings {
        val modeName = prefs.getString(KEY_MODE, ThemeMode.System.name) ?: ThemeMode.System.name
        val mode = ThemeMode.entries.firstOrNull { it.name == modeName } ?: ThemeMode.System
        return ThemeSettings(
            mode = mode,
            dynamicColor = prefs.getBoolean(KEY_DYNAMIC, false),
            accent = AccentPreset.entries.firstOrNull { it.name == prefs.getString(KEY_ACCENT, null) }
                ?: AccentPreset.Blue,
            glass = GlassIntensity.entries.firstOrNull { it.name == prefs.getString(KEY_GLASS, null) }
                ?: GlassIntensity.Standard,
            density = DensityLevel.entries.firstOrNull { it.name == prefs.getString(KEY_DENSITY, null) }
                ?: DensityLevel.Standard,
            showTabLabels = prefs.getBoolean(KEY_TAB_LABELS, true),
            haptics = prefs.getBoolean(KEY_HAPTICS, true)
        )
    }

    fun save(settings: ThemeSettings) {
        prefs.edit()
            .putString(KEY_MODE, settings.mode.name)
            .putBoolean(KEY_DYNAMIC, settings.dynamicColor)
            .putString(KEY_ACCENT, settings.accent.name)
            .putString(KEY_GLASS, settings.glass.name)
            .putString(KEY_DENSITY, settings.density.name)
            .putBoolean(KEY_TAB_LABELS, settings.showTabLabels)
            .putBoolean(KEY_HAPTICS, settings.haptics)
            .apply()
    }

    fun reset() = prefs.edit().clear().apply()

    private companion object {
        // 前两个键与 5.2 的存储格式保持一致，老用户升级后外观不会重置
        const val KEY_MODE = "theme_mode"
        const val KEY_DYNAMIC = "dynamic_color"
        const val KEY_ACCENT = "accent_preset"
        const val KEY_GLASS = "glass_intensity"
        const val KEY_DENSITY = "density_level"
        const val KEY_TAB_LABELS = "show_tab_labels"
        const val KEY_HAPTICS = "haptics_enabled"
    }
}
