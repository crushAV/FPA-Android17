package fpa.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import `fun`.fpa.R

/** 主题模式。 */
enum class ThemeMode(val labelRes: Int, val summaryRes: Int) {
    System(R.string.theme_mode_system, R.string.theme_mode_system_summary),
    Light(R.string.theme_mode_light, R.string.theme_mode_light_summary),
    Dark(R.string.theme_mode_dark, R.string.theme_mode_dark_summary);

    val label: String
        @Composable get() = stringResource(labelRes)

    val summary: String
        @Composable get() = stringResource(summaryRes)
}

/** 强调色预设，用于底栏高亮、选中标记与强调元素。 */
enum class AccentPreset(val labelRes: Int, val color: Color) {
    Blue(R.string.accent_blue, Color(0xFF2F7BFF)),
    Violet(R.string.accent_violet, Color(0xFF7C5CFF)),
    Teal(R.string.accent_teal, Color(0xFF0FA3A3)),
    Green(R.string.accent_green, Color(0xFF2E9E58)),
    Amber(R.string.accent_amber, Color(0xFFDE8A00)),
    Rose(R.string.accent_rose, Color(0xFFDD4762));

    val label: String
        @Composable get() = stringResource(labelRes)
}

/** 液态玻璃底栏的强度档位：模糊半径、折射强度与表面不透明度。 */
enum class GlassIntensity(
    val labelRes: Int,
    val summaryRes: Int,
    val blurDp: Float,
    val lensDp: Float,
    val surfaceAlpha: Float
) {
    Subtle(R.string.glass_subtle, R.string.glass_subtle_summary, 4f, 14f, 0.34f),
    Standard(R.string.common_standard, R.string.glass_standard_summary, 8f, 24f, 0.55f),
    Bold(R.string.glass_strong, R.string.glass_strong_summary, 14f, 36f, 0.72f);

    val label: String
        @Composable get() = stringResource(labelRes)

    val summary: String
        @Composable get() = stringResource(summaryRes)
}

/** 界面密度：影响列表纵向间距与左右留白。 */
enum class DensityLevel(
    val labelRes: Int,
    val summaryRes: Int,
    val gapDp: Int,
    val horizontalDp: Int,
    val listGapDp: Int
) {
    Compact(R.string.density_compact, R.string.density_compact_summary, 10, 12, 8),
    Standard(R.string.common_standard, R.string.density_standard_summary, 14, 16, 10),
    Relaxed(R.string.density_relaxed, R.string.density_relaxed_summary, 18, 20, 14);

    val label: String
        @Composable get() = stringResource(labelRes)

    val summary: String
        @Composable get() = stringResource(summaryRes)
}

/** 全部外观设置，持久化在 SharedPreferences。 */
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = false,
    val accent: AccentPreset = AccentPreset.Blue,
    val glass: GlassIntensity = GlassIntensity.Standard,
    val density: DensityLevel = DensityLevel.Standard,
    val showTabLabels: Boolean = true,
    val haptics: Boolean = true,
    /** 0 表示未启用自定义强调色，否则为保存的 ARGB。 */
    val customAccentArgb: Int = 0,
    /** 预见性返回/转场动画默认跟随强调色，也可单独覆盖。 */
    val animationFollowsAccent: Boolean = true,
    val animationArgb: Int = 0
) {
    val hasCustomAccent: Boolean get() = customAccentArgb != 0
    val accentColor: Color get() = if (customAccentArgb != 0) Color(customAccentArgb) else accent.color
    val animationColor: Color
        get() = if (!animationFollowsAccent && animationArgb != 0) Color(animationArgb) else accentColor
}

/** 页面内可用的间距集合，由 MainScreen 按密度注入，各页面不再写死数值。 */
data class UiSpacing(val gap: Dp, val horizontal: Dp, val listGap: Dp)

/** 液态玻璃样式：模糊半径、折射半径、表面不透明度与当前深浅色，供顶栏等玻璃控件使用。 */
data class GlassStyle(
    val blurDp: Dp,
    val lensDp: Dp,
    val surfaceAlpha: Float,
    val isLight: Boolean
)

val LocalAccentColor = staticCompositionLocalOf { AccentPreset.Blue.color }

val LocalAnimationColor = staticCompositionLocalOf { AccentPreset.Blue.color }

val LocalUiSpacing = staticCompositionLocalOf { UiSpacing(gap = 14.dp, horizontal = 16.dp, listGap = 10.dp) }

val LocalGlassStyle = staticCompositionLocalOf { GlassStyle(blurDp = 8.dp, lensDp = 24.dp, surfaceAlpha = 0.55f, isLight = false) }

/** 玻璃表面底色：与液态玻璃底栏、顶栏、浮层保持同一套深浅色基准。 */
val GlassStyle.surfaceColor: Color
    get() = if (isLight) Color(0xFFFAFAFA) else Color(0xFF141414)

/** 持久化外观设置。 */
class ThemePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("fpa_ui", Context.MODE_PRIVATE)

    fun load(): ThemeSettings {
        cached?.let { return it }
        synchronized(cacheLock) {
            cached?.let { return it }
            val loaded = readFromPrefs()
            cached = loaded
            return loaded
        }
    }

    private fun readFromPrefs(): ThemeSettings {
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
            haptics = prefs.getBoolean(KEY_HAPTICS, true),
            customAccentArgb = prefs.getInt(KEY_CUSTOM_ACCENT, 0),
            animationFollowsAccent = prefs.getBoolean(KEY_ANIM_FOLLOWS_ACCENT, true),
            animationArgb = prefs.getInt(KEY_ANIMATION_COLOR, 0)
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
            .putInt(KEY_CUSTOM_ACCENT, settings.customAccentArgb)
            .putBoolean(KEY_ANIM_FOLLOWS_ACCENT, settings.animationFollowsAccent)
            .putInt(KEY_ANIMATION_COLOR, settings.animationArgb)
            .apply()
        cached = settings
    }

    fun reset() {
        prefs.edit().clear().apply()
        cached = ThemeSettings()
    }

    companion object {
        // 进程级缓存：避免每个二级页面在转场首帧重新读盘解析 SharedPreferences。
        @Volatile
        private var cached: ThemeSettings? = null
        private val cacheLock = Any()

        /** 直接清空共享偏好（如清数据）后让缓存失效，下次 load 重新读取默认值。 */
        @JvmStatic
        fun invalidateCache() {
            synchronized(cacheLock) {
                cached = null
            }
        }

        // 前两个键与 5.2 的存储格式保持一致，老用户升级后外观不会重置
        private const val KEY_MODE = "theme_mode"
        const val KEY_DYNAMIC = "dynamic_color"
        const val KEY_ACCENT = "accent_preset"
        const val KEY_GLASS = "glass_intensity"
        const val KEY_DENSITY = "density_level"
        const val KEY_TAB_LABELS = "show_tab_labels"
        const val KEY_HAPTICS = "haptics_enabled"
        const val KEY_CUSTOM_ACCENT = "custom_accent_argb"
        const val KEY_ANIM_FOLLOWS_ACCENT = "animation_follows_accent"
        const val KEY_ANIMATION_COLOR = "animation_color_argb"
    }
}
