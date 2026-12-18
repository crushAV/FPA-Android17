package `fun`.fpa.ui.vm

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import `fun`.fpa.ui.data.ThemeRepository
import `fun`.fpa.ui.theme.ThemeMode
import `fun`.fpa.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.StateFlow

/**
 * 外观设置 ViewModel：把 [ThemeRepository] 的持久化状态暴露给设置界面。
 */
@HiltViewModel
class ThemeViewModel @Inject constructor(
    private val themeRepository: ThemeRepository,
) : ViewModel() {

    val settings: StateFlow<ThemeSettings> = themeRepository.settings

    fun setMode(mode: ThemeMode) = themeRepository.setMode(mode)

    fun setDynamicColor(enabled: Boolean) = themeRepository.setDynamicColor(enabled)
}
