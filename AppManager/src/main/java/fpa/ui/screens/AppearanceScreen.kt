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
import androidx.compose.ui.res.stringResource

@Composable
fun AppearanceScreen(settings: ThemeSettings, onUpdate: (ThemeSettings) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val accent = if (settings.dynamicColor) colors.primary else settings.accent.color
    val isDark = settings.isDarkTheme(isSystemInDarkTheme())

    Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = stringResource(R.string.tab_appearance),
            subtitle = stringResource(R.string.appearance_subtitle),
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
            SectionHeader(stringResource(R.string.appearance_section_preview))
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
                    text = stringResource(R.string.appearance_preview_note),
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                )
            }

            SectionHeader(stringResource(R.string.appearance_section_theme_mode))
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

            SectionHeader(stringResource(R.string.appearance_section_accent))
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
                    title = stringResource(R.string.appearance_dynamic_color),
                    summary = stringResource(R.string.appearance_dynamic_color_summary),
                    checked = settings.dynamicColor,
                    onCheckedChange = { onUpdate(settings.copy(dynamicColor = it)) }
                )
            }

            SectionHeader(stringResource(R.string.appearance_section_glass_bar))
            SettingsCard {
                BasicComponent(
                    title = stringResource(R.string.appearance_glass_intensity),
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
                    title = stringResource(R.string.appearance_show_tab_labels),
                    summary = stringResource(R.string.appearance_show_tab_labels_summary),
                    checked = settings.showTabLabels,
                    onCheckedChange = { onUpdate(settings.copy(showTabLabels = it)) }
                )
            }

            SectionHeader(stringResource(R.string.appearance_section_interface))
            SettingsCard {
                BasicComponent(
                    title = stringResource(R.string.appearance_density),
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
                    title = stringResource(R.string.appearance_haptics),
                    summary = stringResource(R.string.appearance_haptics_summary),
                    checked = settings.haptics,
                    onCheckedChange = { onUpdate(settings.copy(haptics = it)) }
                )
            }

            SectionHeader(stringResource(R.string.appearance_section_design_notes))
            SettingsCard {
                BasicComponent(
                    title = "Miuix Compose",
                    summary = stringResource(R.string.appearance_miuix_summary),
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
                    title = stringResource(R.string.appearance_section_glass_bar),
                    summary = stringResource(R.string.appearance_glass_summary),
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
                    text = stringResource(R.string.appearance_reset),
                    onClick = { onUpdate(ThemeSettings()) }
                )
            }
        }
    }
}
