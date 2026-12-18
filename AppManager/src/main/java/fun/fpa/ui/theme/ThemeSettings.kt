package `fun`.fpa.ui.theme

/**
 * 主题模式：跟随系统 / 强制浅色 / 强制深色。
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromName(name: String?): ThemeMode =
            entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

/**
 * 外观设置。
 *
 * @property dynamicColor 是否使用 Monet 动态取色（仅 Android 12+ 生效）
 */
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
)
