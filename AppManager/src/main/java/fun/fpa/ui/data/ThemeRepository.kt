package `fun`.fpa.ui.data

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import dagger.hilt.android.qualifiers.ApplicationContext
import `fun`.fpa.ui.theme.ThemeMode
import `fun`.fpa.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 外观设置仓库（MVVM 的 Model 层）。
 *
 * 设置项少且需要「打开应用时立刻拿到」来决定日夜模式，所以用 SharedPreferences
 * 同步读取，再以 [StateFlow] 暴露给 Compose。旧 XML 页面通过
 * [androidx.appcompat.app.AppCompatDelegate] 同步跟随同一套模式。
 */
@Singleton
class ThemeRepository @Inject constructor(
    @ApplicationContext context: Context,
) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<ThemeSettings> = _settings.asStateFlow()

    /** 启动时把持久化的模式应用到平台，保证 XML 页面也跟随。 */
    fun applyPlatformTheme() {
        AppCompatDelegate.setDefaultNightMode(nightModeOf(_settings.value.mode))
    }

    fun setMode(mode: ThemeMode) {
        if (_settings.value.mode == mode) {
            return
        }
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        _settings.update { it.copy(mode = mode) }
        AppCompatDelegate.setDefaultNightMode(nightModeOf(mode))
    }

    fun setDynamicColor(enabled: Boolean) {
        if (_settings.value.dynamicColor == enabled) {
            return
        }
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
        _settings.update { it.copy(dynamicColor = enabled) }
    }

    private fun read(): ThemeSettings = ThemeSettings(
        mode = ThemeMode.fromName(prefs.getString(KEY_MODE, null)),
        dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, true),
    )

    private companion object {
        const val PREFS_NAME = "fpa_ui_settings"
        const val KEY_MODE = "theme_mode"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"

        fun nightModeOf(mode: ThemeMode): Int = when (mode) {
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
    }
}
