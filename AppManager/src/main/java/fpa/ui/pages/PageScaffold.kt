package fpa.ui.pages

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fpa.ui.theme.FpaTheme
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import fpa.ui.theme.ThemePreferences
import fpa.ui.theme.UiSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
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
        CompositionLocalProvider(LocalAccentColor provides accent, LocalUiSpacing provides spacing) {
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
    if (!FpaLoading.visible) return
    val colors = MiuixTheme.colorScheme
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
        Card(modifier = Modifier.padding(horizontal = 44.dp)) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "请稍候…",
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

/** 二级页统一骨架：顶部返回栏 + 内容区。 */
@Composable
fun FpaPage(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MiuixTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    ) {
        PageTopBar(title = title, subtitle = subtitle, onBack = onBack, actions = actions)
        content()
    }
}

/** 顶部返回栏：返回箭头 + 标题/副标题 + 右侧动作。 */
@Composable
fun PageTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                painter = painterResource(R.drawable.icon_chevron_right),
                contentDescription = "返回",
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

/** 全屏二级浮层（选择器、选择弹窗等），铺满当前页面并接管返回键。 */
@Composable
fun FpaSheet(
    title: String,
    subtitle: String? = null,
    onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    BackHandler(onBack = onClose)
    val colors = MiuixTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    ) {
        PageTopBar(title = title, subtitle = subtitle, onBack = onClose)
        content()
    }
}

/** 简单提示弹窗（确认 / 取消）。 */
@Composable
fun FpaMessageDialog(
    title: String,
    message: String?,
    confirmText: String = "知道了",
    dismissText: String? = null,
    onConfirm: () -> Unit = {},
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
                TextButton(text = confirmText, onClick = onConfirm)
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
