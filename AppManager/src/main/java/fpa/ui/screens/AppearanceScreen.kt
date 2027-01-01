package fpa.ui.screens

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import fpa.ui.components.AppearancePreview
import fpa.ui.components.ChoiceRow
import fpa.ui.components.ColorSwatch
import fpa.ui.components.SectionHeader
import fpa.ui.components.SegmentedControl
import fpa.ui.components.SettingsCard
import fpa.ui.components.SwitchRow
import fpa.ui.theme.AccentPreset
import fpa.ui.theme.DensityLevel
import fpa.ui.theme.GlassIntensity
import fpa.ui.theme.LocalUiSpacing
import fpa.ui.theme.ThemeMode
import fpa.ui.theme.ThemeSettings
import fpa.ui.theme.isDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.R

@Composable
fun AppearanceScreen(settings: ThemeSettings, onUpdate: (ThemeSettings) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val accent = if (settings.dynamicColor) colors.primary else settings.accent.color
    val isDark = settings.isDarkTheme(isSystemInDarkTheme())

    Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = "外观",
            subtitle = "主题、强调色与液态玻璃效果",
            color = Color.Transparent,
            defaultWindowInsetsPadding = false
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = spacing.horizontal,
                    end = spacing.horizontal,
                    top = 6.dp,
                    bottom = bottomInset + 112.dp
                ),
            verticalArrangement = Arrangement.spacedBy(spacing.gap)
        ) {
            SectionHeader("预览")
            SettingsCard {
                AppearancePreview(
                    settings = settings,
                    accent = accent,
                    isDark = isDark,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                )
                Text(
                    text = "预览仅示意配色与底栏玻璃效果，实际显示以本机为准",
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                )
            }

            SectionHeader("主题模式")
            SettingsCard {
                ThemeMode.entries.forEach { mode ->
                    ChoiceRow(
                        title = mode.label,
                        summary = mode.summary,
                        selected = settings.mode == mode,
                        onClick = { onUpdate(settings.copy(mode = mode)) }
                    )
                }
            }

            SectionHeader("强调色")
            SettingsCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AccentPreset.entries.forEach { preset ->
                        ColorSwatch(
                            color = preset.color,
                            label = preset.label,
                            selected = settings.accent == preset,
                            onClick = { onUpdate(settings.copy(accent = preset)) }
                        )
                    }
                }
                SwitchRow(
                    title = "动态配色（Monet）",
                    summary = "以强调色为种子生成整套 Material 3 配色，随深浅色自动切换",
                    checked = settings.dynamicColor,
                    onCheckedChange = { onUpdate(settings.copy(dynamicColor = it)) }
                )
            }

            SectionHeader("液态玻璃底栏")
            SettingsCard {
                BasicComponent(
                    title = "玻璃强度",
                    summary = settings.glass.summary
                )
                SegmentedControl(
                    options = GlassIntensity.entries.map { it.label },
                    selectedIndex = GlassIntensity.entries.indexOf(settings.glass),
                    onSelect = { index ->
                        onUpdate(settings.copy(glass = GlassIntensity.entries[index]))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                )
                SwitchRow(
                    title = "显示标签文字",
                    summary = "关闭后底栏只保留图标，占位更低",
                    checked = settings.showTabLabels,
                    onCheckedChange = { onUpdate(settings.copy(showTabLabels = it)) }
                )
            }

            SectionHeader("界面")
            SettingsCard {
                BasicComponent(
                    title = "界面密度",
                    summary = settings.density.summary
                )
                SegmentedControl(
                    options = DensityLevel.entries.map { it.label },
                    selectedIndex = DensityLevel.entries.indexOf(settings.density),
                    onSelect = { index ->
                        onUpdate(settings.copy(density = DensityLevel.entries[index]))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                )
                SwitchRow(
                    title = "触感反馈",
                    summary = "切换标签页时给出轻微振动",
                    checked = settings.haptics,
                    onCheckedChange = { onUpdate(settings.copy(haptics = it)) }
                )
            }

            SectionHeader("设计说明")
            SettingsCard {
                BasicComponent(
                    title = "Miuix Compose",
                    summary = "控件与排版来自 compose-miuix-ui，配色由 Miuix 主题体系生成",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_tab_appearance),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = accent
                        )
                    }
                )
                BasicComponent(
                    title = "液态玻璃底栏",
                    summary = "AndroidLiquidGlass 的 Backdrop 实时采样被覆盖的内容，做模糊、折射与高光",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_tab_tools),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = accent
                        )
                    }
                )
            }

            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                TextButton(
                    text = "恢复默认外观",
                    onClick = { onUpdate(ThemeSettings()) }
                )
            }
        }
    }
}
