package fpa.ui.pages

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import fpa.ui.theme.FpaTheme
import fpa.ui.theme.GlassStyle
import fpa.ui.theme.LocalAccentColor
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
        val accent = if (settings.dynamicColor) colors.primary else settings.accent.color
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

    @JvmStatic
    fun show(text: String?) {
        main.post {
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
            visible = false
            message = null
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
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(140)),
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
                    initialScale = 0.92f,
                    animationSpec = tween(220, easing = FastOutSlowInEasing)
                ) + fadeIn(tween(200)),
                exit = scaleOut(
                    targetScale = 0.95f,
                    animationSpec = tween(140)
                ) + fadeOut(tween(120))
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
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val backdrop = rememberLayerBackdrop()
    Box(modifier = Modifier.fillMaxSize().background(colors.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        ) {
            Spacer(Modifier.height(PageTopBarHeight))
            content()
        }
        PageTopBar(
            title = title,
            subtitle = subtitle,
            onBack = onBack,
            actions = actions,
            backdrop = backdrop,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        )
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

/** 全屏二级浮层（选择器、选择弹窗等），铺满当前页面并接管返回键；顶栏同样使用液态玻璃材质。 */
@Composable
fun FpaSheet(
    title: String,
    subtitle: String? = null,
    onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val backdrop = rememberLayerBackdrop()
    val appear = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val offsetPx = with(LocalDensity.current) { 28.dp.toPx() }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
    }
    val dismiss: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                appear.animateTo(0f, tween(160, easing = FastOutSlowInEasing))
                onClose()
                // 如果父级暂时不允许关闭（例如 Patch 进度还在跑），恢复显示而不是卡死
                closing = false
                appear.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
            }
        }
    }
    BackHandler(onBack = dismiss)
    Box(modifier = Modifier.fillMaxSize().background(colors.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = appear.value
                    translationY = (1f - appear.value) * offsetPx
                }
                .layerBackdrop(backdrop)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        ) {
            Spacer(Modifier.height(PageTopBarHeight))
            content()
        }
        PageTopBar(
            title = title,
            subtitle = subtitle,
            onBack = dismiss,
            backdrop = backdrop,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .graphicsLayer { alpha = appear.value }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        )
    }
}

/** 简单提示弹窗（确认 / 取消）。 */
@Composable
fun FpaMessageDialog(
    title: String,
    message: String?,
    confirmText: String? = null,
    dismissText: String? = null,
    onConfirm: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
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

/** 动作选择弹窗：一个标题 + 若干可选项。 */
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
