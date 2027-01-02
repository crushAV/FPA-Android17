package fpa.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fpa.ui.anim.FpaEaseStandard
import fpa.ui.anim.FpaMotion
import fpa.ui.anim.fpaTween
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.ThemeSettings
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.R
import androidx.compose.ui.res.stringResource
import kotlin.math.roundToInt

/** 分组小标题，统一左侧缩进与配色。 */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(start = 12.dp)
    )
}

/** 设置分组卡片。 */
@Composable
fun SettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(modifier = modifier.fillMaxWidth()) {
        content()
    }
}

/** 单选行，选中时右侧显示强调色对勾。 */
@Composable
fun ChoiceRow(
    title: String,
    summary: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    BasicComponent(
        title = title,
        summary = summary,
        endActions = if (selected) {
            {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = stringResource(R.string.common_selected),
                    modifier = Modifier.size(20.dp),
                    tint = LocalAccentColor.current
                )
            }
        } else null,
        onClick = onClick
    )
}

/** 开关行。 */
@Composable
fun SwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    BasicComponent(
        title = title,
        summary = summary,
        endActions = {
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    )
}

/** 段落式分段选择器：液态玻璃选中胶囊，可点击或横向拖动滑动切换。 */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val outerShape = RoundedCornerShape(14.dp)
    val itemShape = RoundedCornerShape(11.dp)
    val index = selectedIndex.coerceIn(0, options.lastIndex)
    val density = LocalDensity.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            // 横向拖动指示块时不被系统侧滑返回手势抢走触摸
            .systemGestureExclusion()
            .clip(outerShape)
            .background(colors.surfaceContainerHigh.copy(alpha = 0.42f))
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            val itemWidth = maxWidth / options.size.toFloat()
            val itemWidthPx = with(density) { itemWidth.toPx() }
            var dragging by remember { mutableStateOf(false) }
            var dragOffsetPx by remember { mutableStateOf(0f) }
            val dragOffset = with(density) { dragOffsetPx.toDp() }
            val indicatorX by animateDpAsState(
                targetValue = itemWidth * index.toFloat() + dragOffset,
                // 拖拽中零延迟跟手，松手/点击后切换到弹簧收尾。
                animationSpec = if (dragging) fpaTween<Dp>(0) else FpaMotion.SegmentedSnapSpring,
                label = "segmentedIndicator"
            )
            Box(modifier = Modifier.matchParentSize()) {
                Box(
                    modifier = Modifier
                        .offset(x = indicatorX)
                        .width(itemWidth)
                        .fillMaxHeight()
                        .shadow(if (dragging) 8.dp else 3.dp, itemShape, clip = false)
                        .clip(itemShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    colors.background.copy(alpha = if (dragging) 0.98f else 0.92f),
                                    colors.background.copy(alpha = if (dragging) 0.90f else 0.82f)
                                )
                            )
                        )
                        .border(
                            width = 1.dp,
                            brush = Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.72f),
                                    Color.White.copy(alpha = 0.12f)
                                )
                            ),
                            shape = itemShape
                        )
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(options.size, itemWidthPx, index) {
                        if (options.size <= 1 || itemWidthPx <= 0f) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragging = true
                                dragOffsetPx = 0f
                            },
                            onDragEnd = {
                                val total = index.toFloat() + dragOffsetPx / itemWidthPx
                                val target = total.roundToInt().coerceIn(0, options.lastIndex)
                                dragging = false
                                dragOffsetPx = 0f
                                if (target != index) onSelect(target)
                            },
                            onDragCancel = {
                                dragging = false
                                dragOffsetPx = 0f
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val minOffset = -index * itemWidthPx
                                val maxOffset = (options.lastIndex - index) * itemWidthPx
                                dragOffsetPx = (dragOffsetPx + dragAmount).coerceIn(minOffset, maxOffset)
                            }
                        )
                    }
            ) {
                options.forEachIndexed { i, label ->
                    val selected = i == index
                    val textColor by animateColorAsState(
                        targetValue = if (selected) accent else colors.onSurfaceVariantSummary,
                        animationSpec = fpaTween<Color>(FpaMotion.SEGMENTED_TEXT_COLOR, FpaEaseStandard),
                        label = "segmentedTextColor"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(itemShape)
                            .clickable { onSelect(i) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MiuixTheme.textStyles.footnote2,
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

/** 强调色色块。 */
@Composable
fun ColorSwatch(
    color: Color,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MiuixTheme.colorScheme
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(color)
                .then(
                    if (selected) {
                        Modifier.border(2.dp, colors.onSurface.copy(alpha = 0.75f), RoundedCornerShape(15.dp))
                    } else {
                        Modifier
                    }
                )
                .clickable(onClick = onClick)
        )
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = if (selected) colors.onSurface else colors.onSurfaceVariantSummary
        )
    }
}

/**
 * 外观实时预览：左侧模拟当前主题下的列表卡片，右侧模拟悬浮玻璃底栏。
 * 仅用于展示设置结果，不参与真实布局。
 */
@Composable
fun AppearancePreview(settings: ThemeSettings, accent: Color, isDark: Boolean, modifier: Modifier = Modifier) {
    val colors = MiuixTheme.colorScheme
    val surfaceTop = if (isDark) Color(0xFF23252B) else Color(0xFFF3F4F7)
    val surfaceBottom = if (isDark) Color(0xFF15161A) else Color(0xFFE7E9EE)
    val glassAlpha = settings.glass.surfaceAlpha

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(surfaceTop, surfaceBottom)))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.22f))
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier
                        .height(7.dp)
                        .fillMaxWidth(0.45f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.onSurface.copy(alpha = 0.55f))
                )
                Box(
                    Modifier
                        .height(6.dp)
                        .fillMaxWidth(0.3f)
                        .clip(RoundedCornerShape(3.dp))
                        .background(colors.onSurfaceVariantSummary.copy(alpha = 0.45f))
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        // 模拟悬浮玻璃底栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            (if (isDark) Color.White else Color.White).copy(alpha = glassAlpha * 0.5f),
                            (if (isDark) Color.Black else Color.White).copy(alpha = glassAlpha * 0.35f)
                        )
                    )
                )
                .border(
                    0.7.dp,
                    Color.White.copy(alpha = if (isDark) 0.16f else 0.5f),
                    CircleShape
                )
                .padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(4) { index ->
                Box(
                    Modifier
                        .size(if (index == 1) 9.dp else 7.dp)
                        .clip(CircleShape)
                        .background(
                            if (index == 1) accent else colors.onSurfaceVariantSummary.copy(alpha = 0.5f)
                        )
                )
            }
        }
        if (settings.showTabLabels) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                listOf(
                    stringResource(R.string.tab_apps),
                    stringResource(R.string.tab_tools),
                    stringResource(R.string.tab_appearance),
                    stringResource(R.string.tab_about)
                ).forEachIndexed { index, label ->
                    Text(
                        text = label,
                        style = MiuixTheme.textStyles.footnote2,
                        color = if (index == 1) accent else colors.onSurfaceVariantSummary,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 2.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
