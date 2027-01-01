package fpa.ui.anim

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** iOS 风格缓出曲线：起步快、收尾柔，用于 Tab 与浮层转场。 */
val FpaEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** iOS 风格标准曲线，用于色彩与透明度过渡。 */
val FpaEaseStandard = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/**
 * 统一按压反馈：按下时轻微缩放，松手/取消时弹簧回弹。
 *
 * 只观察 Initial 阶段的指针事件，不消费事件，所以不会影响内部 Card / BasicComponent 的点击与长按。
 * 动画使用 Compose 的 spring，会自动遵循系统的动画时长缩放设置。
 */
fun Modifier.fpaPressFeedback(
    enabled: Boolean = true,
    pressedScale: Float = 0.97f
): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.55f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "fpaPressScale"
    )
    this
        // 在图层阶段读取动画值，按压回弹时只更新 RenderNode 而不重组整项内容
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
        .pointerInput(enabled) {
            if (!enabled) {
                pressed = false
                return@pointerInput
            }
            awaitPointerEventScope {
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val anyDown = event.changes.any { it.pressed }
                        if (anyDown != pressed) {
                            pressed = anyDown
                        }
                    }
                } finally {
                    pressed = false
                }
            }
        }
}
