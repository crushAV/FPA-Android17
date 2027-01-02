package fpa.ui.pages

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import fpa.ui.anim.FpaEaseOut
import fpa.ui.theme.FpaTheme
import fpa.ui.theme.GlassStyle
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalAnimationColor
import fpa.ui.theme.LocalGlassStyle
import fpa.ui.theme.LocalUiSpacing
import fpa.ui.theme.ThemePreferences
import fpa.ui.theme.UiSpacing
import fpa.ui.theme.isDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import `fun`.fpa.R

/** 二级页面的主题宿主：读取外观设置并注入 Miuix 主题、强调色与间距令牌。 */
@Composable
fun FpaPageTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings = remember { ThemePreferences(context).load() }
    FpaTheme(settings = settings) {
        val colors = MiuixTheme.colorScheme
        val accent = if (settings.dynamicColor) colors.primary else settings.accentColor
        val spacing = remember(settings.density) {
            with(settings.density) {
                UiSpacing(gap = gapDp.dp, horizontal = horizontalDp.dp, listGap = listGapDp.dp)
            }
        }
        val glassStyle = GlassStyle(
            blurDp = settings.glass.blurDp.dp,
            lensDp = settings.glass.lensDp.dp,
            surfaceAlpha = settings.glass.surfaceAlpha,
            isLight = !settings.isDarkTheme(isSystemInDarkTheme())
        )
        CompositionLocalProvider(
            LocalAccentColor provides accent,
            LocalAnimationColor provides settings.animationColor,
            LocalUiSpacing provides spacing,
            LocalGlassStyle provides glassStyle
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                content()
                FpaLoadingOverlay()
            }
        }
    }
}

/** 全局加载遮罩的状态，由 Async.runLoading 驱动，所有 Compose 页面共用同一个展示层。 */
object FpaLoading {
    private val main = Handler(Looper.getMainLooper())

    var visible by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var activeCount = 0

    @JvmStatic
    fun show(text: String?) {
        main.post {
            activeCount++
            message = text
            visible = true
        }
    }

    @JvmStatic
    fun setText(text: String?) {
        main.post { message = text }
    }

    @JvmStatic
    fun hide() {
        main.post {
            if (activeCount > 0) activeCount--
            if (activeCount == 0) {
                visible = false
                message = null
            }
        }
    }
}

/** 加载遮罩：半透明底 + 居中卡片，拦截下层点击。 */
@Composable
fun FpaLoadingOverlay() {
    val visible = FpaLoading.visible
    val colors = MiuixTheme.colorScheme
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200, easing = FpaEaseOut)),
        exit = fadeOut(tween(160, easing = FpaEaseOut)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = scaleIn(
                    initialScale = 0.94f,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(tween(180, easing = FpaEaseOut)),
                exit = scaleOut(
                    targetScale = 0.96f,
                    animationSpec = tween(140, easing = FpaEaseOut)
                ) + fadeOut(tween(120, easing = FpaEaseOut))
            ) {
                Card(modifier = Modifier.padding(horizontal = 44.dp)) {
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.common_please_wait),
                            style = MiuixTheme.textStyles.subtitle,
                            color = colors.onSurface
                        )
                        val msg = FpaLoading.message
                        if (!msg.isNullOrEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = msg,
                                style = MiuixTheme.textStyles.footnote1,
                                color = colors.onSurfaceVariantSummary
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        LinearProgressIndicator(modifier = Modifier.width(160.dp))
                    }
                }
            }
        }
    }
}

/** 顶栏高度：内容层与玻璃顶栏共用，保证内容从顶栏下方开始。 */
val PageTopBarHeight = 56.dp

/**
 * 二级页统一骨架：液态玻璃顶栏 + 内容区。
 * 内容层铺在 [layerBackdrop] 里，顶栏用 [drawBackdrop] 对下层做模糊与提亮，与首页悬浮底栏同一套 Backdrop 效果。
 */
@Composable
fun FpaPage(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    backEnabled: Boolean = true,
    interceptBack: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val animationColor = LocalAnimationColor.current
    val backdrop = rememberLayerBackdrop()
    var glassReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // 转场首帧先画纯色顶栏，等 Activity 打开动画接近结束再启用玻璃模糊，避免首帧创建 RenderEffect 掉帧。
        delay(280)
        glassReady = true
    }
    val pageBack = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // 默认不注册返回拦截，让系统在 Android 15+ / 17 上直接驱动跨 Activity 的预测性返回转场；
    // 只有页面自身需要“返回前确认/取消”时才接管并做应用内跟手动画。
    if (interceptBack) {
        val settleBack: () -> Unit = {
            if (backEnabled) {
                scope.launch {
                    try {
                        pageBack.animateTo(1f, tween(120, easing = FastOutSlowInEasing))
                        onBack()
                        pageBack.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
                    } catch (c: CancellationException) {
                        pageBack.snapTo(0f)
                    }
                }
            }
        }
        PredictiveBackHandler(enabled = backEnabled) { backEvents ->
            try {
                backEvents.collect { event ->
                    pageBack.snapTo(event.progress.coerceIn(0f, 1f))
                }
                settleBack()
            } catch (c: CancellationException) {
                scope.launch {
                    pageBack.animateTo(
                        0f,
                        spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
                    )
                }
                throw c
            }
        }
    } else if (!backEnabled) {
        // 非拦截页面把返回临时关掉（例如内部全屏编辑层由外层 PredictiveBackHandler 接管）时由调用方负责；
        // 这里不再注册 BackHandler，避免抢占外层手势。真正需要“开启返回拦截但暂时不可返回”的页面
        // 由 interceptBack 分支下面的 BackHandler 吞掉。
    }
    if (interceptBack && !backEnabled) {
        // 页面声明了返回拦截（例如退出确认/正在 Patch）但当前不可返回：吞掉系统返回，避免穿透结束宿主 Activity。
        BackHandler(enabled = true) { }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .preferredFrameRate(FrameRateCategory.High)
            .background(colors.background)
            .drawBehind {
                val p = pageBack.value
                if (p > 0.001f) {
                    drawRect(animationColor.copy(alpha = 0.16f * p))
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = pageBack.value
                    // 预测性返回保持页面不透明，仅做跟手位移/缩小与压暗，避免渐隐感。
                    translationX = p * size.width * 0.24f
                    val scale = 1f - p * 0.045f
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (glassReady) Modifier.layerBackdrop(backdrop) else Modifier)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            ) {
                Spacer(Modifier.height(PageTopBarHeight))
                // 大屏/折叠屏适配：内容区限制最大宽度并居中，避免超宽列表拉伸难读。
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .widthIn(max = 840.dp)
                            .fillMaxWidth()
                    ) {
                        content()
                    }
                }
            }
            PageTopBar(
                title = title,
                subtitle = subtitle,
                onBack = onBack,
                actions = actions,
                backdrop = if (glassReady) backdrop else null,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            )
        }
    }
}

/** 顶部返回栏：返回箭头 + 标题/副标题 + 右侧动作；传入 [backdrop] 时以液态玻璃材质绘制。 */
@Composable
fun PageTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    backdrop: Backdrop? = null,
    modifier: Modifier = Modifier
) {
    val colors = MiuixTheme.colorScheme
    val glass = LocalGlassStyle.current
    val barModifier = if (backdrop != null) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { RectangleShape },
            effects = {
                vibrancy()
                blur(glass.blurDp.toPx())
            },
            onDrawSurface = {
                val surface = if (glass.isLight) Color(0xFFFAFAFA) else Color(0xFF141414)
                drawRect(surface.copy(alpha = glass.surfaceAlpha))
            }
        )
    } else {
        Modifier.background(colors.background)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(PageTopBarHeight)
            .then(barModifier)
            .padding(start = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                painter = painterResource(R.drawable.icon_chevron_right),
                contentDescription = stringResource(R.string.common_back),
                modifier = Modifier
                    .size(22.dp)
                    .rotate(180f),
                tint = colors.onSurface
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 2.dp)
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.title3,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrEmpty()) {
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        actions()
    }
}

/** 悬浮液态玻璃胶囊栏：置于内容层之上，实时模糊、折射与高光提亮下方滚动内容。 */
@Composable
fun FpaFloatingGlassBar(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    shape: Shape = Capsule(),
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val glass = LocalGlassStyle.current
    val surface = if (glass.isLight) Color(0xFFFAFAFA) else Color(0xFF141414)
    val rim = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (glass.isLight) 0.78f else 0.30f),
            Color.White.copy(alpha = 0.04f)
        )
    )
    val lensPx = with(LocalDensity.current) { (glass.lensDp * 0.45f).toPx() }
    val innerShadowRadius = 8.dp
    val glassModifier = if (enabled) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(glass.blurDp.toPx())
                lens(lensPx, lensPx)
            },
            highlight = {
                Highlight.Default.copy(alpha = if (glass.isLight) 0.86f else 0.58f)
            },
            shadow = {
                Shadow(alpha = if (glass.isLight) 0.16f else 0.30f)
            },
            innerShadow = {
                InnerShadow(radius = innerShadowRadius, alpha = if (glass.isLight) 0.10f else 0.18f)
            },
            onDrawSurface = {
                drawRect(surface.copy(alpha = glass.surfaceAlpha))
            }
        )
    } else {
        Modifier.background(surface.copy(alpha = glass.surfaceAlpha), shape)
    }
    Row(
        modifier = modifier
            .then(glassModifier)
            .border(0.8.dp, rim, shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** 全屏二级浮层（选择器、选择弹窗等），铺满当前页面并接管返回键与预测性返回手势。 */
@Composable
fun FpaSheet(
    title: String,
    subtitle: String? = null,
    onClose: () -> Unit,
    dismissable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val animationColor = LocalAnimationColor.current
    val backdrop = rememberLayerBackdrop()
    var glassReady by remember { mutableStateOf(false) }
    val appear = remember { Animatable(0f) }
    val backProgress = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val offsetPx = with(LocalDensity.current) { 28.dp.toPx() }
    val sheetShape = remember { RoundedCornerShape(28.dp) }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, tween(300, easing = FpaEaseOut))
    }
    LaunchedEffect(Unit) {
        // 浮层入场首帧先画纯色顶栏，入场动画接近结束再启用玻璃模糊。
        delay(220)
        glassReady = true
    }
    fun resetAfterClose() {
        // 父级正常关闭时本浮层会在下一帧移出组合，作用域随之取消；
        // 若父级拒绝关闭（例如补丁进行中），延时后恢复显示与交互，避免停在不可见状态。
        scope.launch {
            delay(60)
            closing = false
            backProgress.snapTo(0f)
            if (appear.value < 0.999f) {
                appear.animateTo(1f, tween(200, easing = FpaEaseOut))
            }
        }
    }
    val dismiss: () -> Unit = {
        if (dismissable && !closing) {
            closing = true
            scope.launch {
                appear.animateTo(0f, tween(180, easing = FpaEaseOut))
                onClose()
                // 如果父级暂时不允许关闭（例如 Patch 进度还在跑），恢复显示而不是卡死
                resetAfterClose()
            }
        }
    }
    val settleCommittedBack: () -> Unit = {
        if (dismissable && !closing) {
            closing = true
            scope.launch {
                backProgress.animateTo(1f, tween(160, easing = FpaEaseOut))
                onClose()
                resetAfterClose()
            }
        }
    }
    // 不可关闭或正在播放关闭动画时必须吞掉系统返回，避免手势穿透后直接结束宿主 Activity。
    BackHandler(enabled = !dismissable || closing) { }
    PredictiveBackHandler(enabled = dismissable && !closing) { backEvents ->
        try {
            backEvents.collect { event ->
                val progress = event.progress.coerceIn(0f, 1f)
                backProgress.snapTo(progress)
            }
            // 手势正常结束：提交返回
            settleCommittedBack()
        } catch (c: CancellationException) {
            // 手势取消：弹簧回弹到原位置
            scope.launch {
                backProgress.animateTo(
                    0f,
                    spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
                )
            }
            throw c
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .preferredFrameRate(FrameRateCategory.High)
            // 返回手势进行时，底层页面被动画色轻微染色；在绘制阶段读取进度，避免每个手势事件触发重组
            .drawBehind {
                val p = backProgress.value
                if (p > 0.001f) {
                    drawRect(animationColor.copy(alpha = 0.18f * p))
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = backProgress.value
                    val a = appear.value
                    // 返回手势不叠透明度渐隐；只有打开浮层时用 appear 做入场。
                    alpha = a
                    translationX = p * size.width * 0.24f
                    translationY = (1f - a) * offsetPx
                    val scale = 1f - p * 0.045f
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                    shape = sheetShape
                    clip = p > 0.001f
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background)
                    .then(if (glassReady) Modifier.layerBackdrop(backdrop) else Modifier)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            ) {
                Spacer(Modifier.height(PageTopBarHeight))
                // 大屏/折叠屏适配：内容区限制最大宽度并居中，避免超宽列表拉伸难读。
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .widthIn(max = 840.dp)
                            .fillMaxWidth()
                    ) {
                        content()
                    }
                }
            }
            PageTopBar(
                title = title,
                subtitle = subtitle,
                onBack = dismiss,
                backdrop = if (glassReady) backdrop else null,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            )
        }
    }
}

/** 简单提示弹窗（确认 / 取消）。Miuix WindowDialog 基于 Compose Dialog，返回手势由系统预测性返回处理。 */
@Composable
fun FpaMessageDialog(
    title: String,
    message: String?,
    confirmText: String? = null,
    dismissText: String? = null,
    onConfirm: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onCancel: (() -> Unit)? = null
) {
    WindowDialog(show = true, title = title, onDismissRequest = { (onCancel ?: onDismiss).invoke() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
        ) {
            if (!message.isNullOrEmpty()) {
                Text(
                    text = message,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                horizontalArrangement = Arrangement.End
            ) {
                if (dismissText != null) {
                    TextButton(text = dismissText, onClick = onDismiss)
                }
                TextButton(
                    text = confirmText ?: stringResource(R.string.common_got_it),
                    onClick = { (onConfirm ?: onDismiss).invoke() }
                )
            }
        }
    }
}

/** 动作选择弹窗：一个标题 + 若干可选项。Miuix WindowDialog 基于 Compose Dialog，返回手势由系统预测性返回处理。 */
@Composable
fun FpaActionListDialog(
    title: String,
    options: List<String>,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MiuixTheme.colorScheme
    WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
        ) {
            options.forEachIndexed { index, option ->
                Text(
                    text = option,
                    style = MiuixTheme.textStyles.body2,
                    color = colors.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            onSelect(index)
                        }
                        .padding(horizontal = 6.dp, vertical = 14.dp)
                )
            }
        }
    }
}

/** 把 Drawable 转成 Compose 用的 ImageBitmap（列表图标用）。 */
fun drawableToImageBitmap(drawable: Drawable?, size: Int = 128): ImageBitmap? {
    if (drawable == null) return null
    return try {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        bitmap.asImageBitmap()
    } catch (t: Throwable) {
        null
    }
}
