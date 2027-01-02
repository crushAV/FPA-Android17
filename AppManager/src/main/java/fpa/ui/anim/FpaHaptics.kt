package fpa.ui.anim

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/**
 * 全局触感入口：仅使用 Compose 自带的 HapticFeedback（免 VIBRATE 权限），
 * 并统一遵守外观设置里的触感开关；本轮不引入 VibrationEffect 组合波形。
 */
object FpaHaptics {
    fun tabSelected(haptic: HapticFeedback, enabled: Boolean) {
        if (enabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
}
