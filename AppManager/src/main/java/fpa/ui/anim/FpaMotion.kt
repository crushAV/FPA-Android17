package fpa.ui.anim

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/** iOS 风格缓出曲线：起步快、收尾柔，用于 Tab 与浮层转场。 */
val FpaEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** iOS 风格标准曲线，用于色彩与透明度过渡。 */
val FpaEaseStandard = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/**
 * 全局动效令牌：按“语义角色”保存现有动画参数，而不是把不同节奏强行合并成一个时长。
 * 这样统一入口的同时不会改变已经调好的跟手和转场手感。
 */
object FpaMotion {
    // 预测性返回：提交与复位
    const val BACK_COMMIT = 120
    const val BACK_SETTLE = 180

    // 二级 Activity 转场（需与 res/anim/fpa_page_*.xml 的 duration 手工同步）
    const val PAGE_OPEN = 320
    const val PAGE_CLOSE = 300

    // 首页四栏切换
    const val TAB_ENTER_FADE = 280
    const val TAB_ENTER_MOTION = 360
    const val TAB_EXIT_FADE = 200
    const val TAB_EXIT_MOTION = 300
    const val TAB_ENTER_SCALE = 0.985f

    // 全屏浮层 FpaSheet
    const val SHEET_ENTER = 300
    const val SHEET_EXIT = 180
    const val SHEET_REOPEN = 200
    const val SHEET_BACK_COMMIT = 160

    // 签名编辑浮层
    const val SIGNATURE_FORM_CLOSE = 180

    // 启动页
    const val SPLASH_EXIT = 240
    const val SPLASH_ALPHA = 280
    const val SPLASH_RISE = 340

    // 全局加载遮罩
    const val LOADING_FADE_IN = 200
    const val LOADING_FADE_OUT = 160
    const val LOADING_CARD_IN = 180
    const val LOADING_CARD_OUT = 140
    const val LOADING_CARD_FADE_OUT = 120

    // 分段选择器
    const val SEGMENTED_SNAP = 320
    const val SEGMENTED_TEXT_COLOR = 220

    // 预测性返回视觉变换系数
    const val BACK_TRANSLATION_FRACTION = 0.24f
    const val BACK_SCALE_REDUCTION = 0.045f
    const val BACK_DIM_TAB = 0.14f
    const val BACK_DIM_PAGE = 0.16f
    const val BACK_DIM_SHEET = 0.18f

    // 按压反馈
    const val PRESSED_SCALE = 0.97f

    /** 预测性返回取消后的统一回弹：轻微阻尼、无过冲。 */
    val BackCancelSpring = spring<Float>(
        dampingRatio = 0.82f,
        stiffness = Spring.StiffnessMediumLow
    )

    /** 统一按压反馈弹簧：保留现状的轻微回弹和快速收尾。 */
    val PressSpring = spring<Float>(
        dampingRatio = 0.55f,
        stiffness = Spring.StiffnessMedium
    )

    // ---- 弹簧物理动效令牌（6.1.6 起全局交互动效从 tween 迁移到可中断的弹簧）----

    /** 首页四栏内容切换的横向位移：轻微阻尼、无过冲，与底栏拖动惯性呼应。 */
    val TabSlideSpring = spring<IntOffset>(
        dampingRatio = 0.86f,
        stiffness = 520f,
        visibilityThreshold = IntOffset.VisibilityThreshold
    )

    /** 首页四栏内容切换的缩放弹簧：收尾干脆，避免页面像“弹出来”。 */
    val TabScaleSpring = spring<Float>(
        dampingRatio = 0.9f,
        stiffness = 520f,
        visibilityThreshold = 0.001f
    )

    /** 普通浮层入场弹簧：轻微回弹，用于不可整页侧滑的面板。 */
    val SheetEnterSpring = spring<Float>(
        dampingRatio = 0.82f,
        stiffness = 440f,
        visibilityThreshold = 0.001f
    )

    /** 普通浮层退场弹簧：阻尼更高、收敛更快，避免关闭拖沓。 */
    val SheetExitSpring = spring<Float>(
        dampingRatio = 0.94f,
        stiffness = 640f,
        visibilityThreshold = 0.001f
    )

    /** 整页侧滑浮层开合弹簧：临界阻尼，不错过 0/1 边界，不产生裁切抖动。 */
    val PageSlideSpring = spring<Float>(
        dampingRatio = 1f,
        stiffness = 500f,
        visibilityThreshold = 0.001f
    )

    /** 预测性返回松手提交：短促临界阻尼弹簧，约等于原来的 120ms 提交节奏。 */
    val BackCommitSpring = spring<Float>(
        dampingRatio = 1f,
        stiffness = 900f,
        visibilityThreshold = 0.001f
    )

    /** 分段选择器指示块点击切换：带一点弹性，拖拽释放后从当前位置续接。 */
    val SegmentedSnapSpring = spring<Dp>(
        dampingRatio = 0.78f,
        stiffness = 520f,
        visibilityThreshold = 0.5.dp
    )

    /** 启动页副标题上浮：柔和阻尼，配合图标的低弹弹簧入场。 */
    val SplashRiseSpring = spring<Float>(
        dampingRatio = 0.8f,
        stiffness = 260f,
        visibilityThreshold = 0.05f
    )
}

/** 按统一缓出曲线的 tween，供所有 Compose 显式时长动画使用（泛型以兼容 Float / Dp / Color 等动画值）。 */
fun <T> fpaTween(
    durationMillis: Int,
    easing: Easing = FpaEaseOut
): TweenSpec<T> = tween(durationMillis, easing = easing)

/**
 * 统一按压反馈：按下时轻微缩放，松手/取消时弹簧回弹。
 *
 * 只观察 Initial 阶段的指针事件，不消费事件，所以不会影响内部 Card / BasicComponent 的点击与长按。
 * 动画使用 Compose 的 spring，会自动遵循系统的动画时长缩放设置。
 */
fun Modifier.fpaPressFeedback(
    enabled: Boolean = true,
    pressedScale: Float = FpaMotion.PRESSED_SCALE
): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = FpaMotion.PressSpring,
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
