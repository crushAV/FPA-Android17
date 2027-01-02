package fpa.ui.anim

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 统一的预测性返回手势入口。
 *
 * - 跟手阶段：把系统返回进度写入 [progress]，各页面自行读取并绘制位移/缩放/压染；
 * - 松手提交：先同步调用 [onSettle]（例如设置 closing 阻止重复返回），再在组合协程里执行 [onCommit]；
 * - 手势取消：由 [onCancel] 统一回弹（默认使用 [FpaMotion.BackCancelSpring]）。
 *
 * 提交/取消动画都从当前手势进度续接，因此天然可被中途打断或反向。
 */
@Composable
fun rememberPredictiveBackProgress(
    enabled: Boolean,
    onSettle: () -> Unit = {},
    onCommit: suspend (Animatable<Float, AnimationVector1D>) -> Unit,
    onCancel: suspend (Animatable<Float, AnimationVector1D>) -> Unit = {
        it.animateTo(0f, FpaMotion.BackCancelSpring)
    }
): Animatable<Float, AnimationVector1D> {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentOnSettle by rememberUpdatedState(onSettle)
    val currentOnCommit by rememberUpdatedState(onCommit)
    val currentOnCancel by rememberUpdatedState(onCancel)

    PredictiveBackHandler(enabled = enabled) { backEvents ->
        try {
            backEvents.collect { event ->
                progress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            currentOnSettle()
            scope.launch { currentOnCommit(progress) }
        } catch (c: CancellationException) {
            scope.launch { currentOnCancel(progress) }
            throw c
        }
    }
    return progress
}

/** 返回手势进行时的底层压染层；只在绘制阶段读取进度，避免每个手势事件触发重组。 */
fun Modifier.fpaPredictiveBackDim(
    progress: () -> Float,
    color: Color,
    maxAlpha: Float
): Modifier = drawBehind {
    val p = progress()
    if (p > 0.001f) {
        drawRect(color.copy(alpha = maxAlpha * p))
    }
}

/** 返回手势进行时的页面跟手位移与缩放（不透明渐隐，避免页面像淡出）。 */
fun Modifier.fpaPredictiveBackTransform(progress: () -> Float): Modifier = graphicsLayer {
    val p = progress()
    translationX = p * size.width * FpaMotion.BACK_TRANSLATION_FRACTION
    val scale = 1f - p * FpaMotion.BACK_SCALE_REDUCTION
    scaleX = scale
    scaleY = scale
    transformOrigin = TransformOrigin(0.5f, 0.5f)
}
