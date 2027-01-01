package fpa.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.R
import fpa.ui.theme.ThemeMode
import fpa.ui.theme.ThemeSettings

@Composable
fun AppearanceScreen(settings: ThemeSettings, onUpdate: (ThemeSettings) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = "外观",
            subtitle = "Miuix 设计语言与 Monet 动态取色",
            color = Color.Transparent,
            defaultWindowInsetsPadding = false
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottomInset + 112.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SectionLabel("主题模式")
            Card(modifier = Modifier.fillMaxWidth()) {
                ThemeMode.entries.forEach { mode ->
                    BasicComponent(
                        title = mode.label,
                        summary = mode.summary,
                        endActions = if (settings.mode == mode) {
                            {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = "已选择",
                                    modifier = Modifier.size(20.dp),
                                    tint = colors.primary
                                )
                            }
                        } else null,
                        onClick = { onUpdate(settings.copy(mode = mode)) }
                    )
                }
            }

            SectionLabel("动态取色")
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "Monet 动态配色",
                    summary = "基于 FPA 蓝生成整套 Material 3 配色，随深浅色自动切换",
                    endActions = {
                        Switch(
                            checked = settings.dynamicColor,
                            onCheckedChange = { onUpdate(settings.copy(dynamicColor = it)) }
                        )
                    }
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Swatch(colors.primary)
                        Swatch(colors.secondaryContainer)
                        Swatch(colors.tertiaryContainer)
                        Swatch(colors.primaryContainer)
                        Swatch(colors.surfaceContainerHigh)
                    }
                }
            }

            SectionLabel("界面说明")
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "Miuix Compose",
                    summary = "控件与排版基于 compose-miuix-ui 的 Miuix 组件库",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_tab_appearance),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = colors.primary
                        )
                    }
                )
                BasicComponent(
                    title = "液态玻璃底栏",
                    summary = "悬浮底栏使用 AndroidLiquidGlass 的 Backdrop 实现实时模糊与折射",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_tab_tools),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = colors.primary
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(start = 12.dp)
    )
}

@Composable
private fun Swatch(color: Color) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(color)
    )
}
