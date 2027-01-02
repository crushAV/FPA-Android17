package fpa.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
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
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import androidx.compose.foundation.background
import `fun`.fpa.R
import androidx.compose.ui.res.stringResource

@Composable
fun AppearanceScreen(settings: ThemeSettings, onUpdate: (ThemeSettings) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val accent = if (settings.dynamicColor) colors.primary else settings.accentColor
    val isDark = settings.isDarkTheme(isSystemInDarkTheme())
    var colorTarget by remember { mutableStateOf<ColorTarget?>(null) }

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
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AccentPreset.entries.forEach { preset ->
                        ColorSwatch(
                            color = preset.color,
                            label = preset.label,
                            selected = !settings.hasCustomAccent && settings.accent == preset,
                            onClick = { onUpdate(settings.copy(accent = preset, customAccentArgb = 0)) }
                        )
                    }
                    ColorSwatch(
                        color = if (settings.hasCustomAccent) settings.accentColor else Color(0xFF9E9E9E),
                        label = stringResource(R.string.accent_custom),
                        selected = settings.hasCustomAccent,
                        onClick = { colorTarget = ColorTarget.Accent }
                    )
                }
                SwitchRow(
                    title = stringResource(R.string.appearance_dynamic_color),
                    summary = stringResource(R.string.appearance_dynamic_color_summary),
                    checked = settings.dynamicColor,
                    onCheckedChange = { onUpdate(settings.copy(dynamicColor = it)) }
                )
            }

            SectionHeader(stringResource(R.string.appearance_section_motion))
            SettingsCard {
                SwitchRow(
                    title = stringResource(R.string.animation_follow_accent_title),
                    summary = stringResource(R.string.animation_follow_accent_summary),
                    checked = settings.animationFollowsAccent,
                    onCheckedChange = { onUpdate(settings.copy(animationFollowsAccent = it)) }
                )
                BasicComponent(
                    title = stringResource(R.string.animation_color_title),
                    summary = if (settings.animationFollowsAccent) {
                        stringResource(R.string.animation_color_follows_accent_summary)
                    } else {
                        stringResource(R.string.color_hex_format, settings.animationColor.toArgb().let { argb ->
                            String.format(Locale.US, "#%06X", argb and 0xFFFFFF)
                        })
                    },
                    startAction = {
                        Box(
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(24.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(settings.animationColor)
                        )
                    },
                    onClick = { colorTarget = ColorTarget.Animation }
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

    colorTarget?.let { target ->
        val initial = when (target) {
            ColorTarget.Accent -> if (settings.dynamicColor) colors.primary else settings.accentColor
            ColorTarget.Animation -> settings.animationColor
        }
        FpaColorPickerDialog(
            title = stringResource(
                if (target == ColorTarget.Accent) R.string.accent_custom_picker_title
                else R.string.animation_color_picker_title
            ),
            initial = initial,
            onDismiss = { colorTarget = null },
            onConfirm = { picked ->
                val opaque = picked.copy(alpha = 1f).toArgb()
                when (target) {
                    ColorTarget.Accent -> onUpdate(settings.copy(customAccentArgb = if (opaque == 0) 0xFF000000.toInt() else opaque))
                    ColorTarget.Animation -> onUpdate(
                        settings.copy(animationArgb = if (opaque == 0) 0xFF000000.toInt() else opaque, animationFollowsAccent = false)
                    )
                }
                colorTarget = null
            }
        )
    }
}

private enum class ColorTarget { Accent, Animation }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FpaColorPickerDialog(
    title: String,
    initial: Color,
    onDismiss: () -> Unit,
    onConfirm: (Color) -> Unit
) {
    var r by remember { mutableIntStateOf((initial.red * 255f).roundToInt().coerceIn(0, 255)) }
    var g by remember { mutableIntStateOf((initial.green * 255f).roundToInt().coerceIn(0, 255)) }
    var b by remember { mutableIntStateOf((initial.blue * 255f).roundToInt().coerceIn(0, 255)) }
    fun rgbHex(): String = String.format(Locale.US, "%02X%02X%02X", r, g, b)
    var hexText by remember { mutableStateOf(rgbHex()) }
    val colors = MiuixTheme.colorScheme
    val validHex = hexText.length == 6 && hexText.all { it.isDigit() || it in 'A'..'F' }
    fun updateHexFromRgb() {
        hexText = rgbHex()
    }
    WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(r, g, b))
            )
            TextField(
                value = hexText,
                onValueChange = { raw ->
                    val cleaned = raw.trim().removePrefix("#").filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
                        .take(6).uppercase()
                    hexText = cleaned
                    if (cleaned.length == 6) {
                        val value = cleaned.toInt(16)
                        r = (value shr 16) and 0xFF
                        g = (value shr 8) and 0xFF
                        b = value and 0xFF
                    }
                },
                label = stringResource(R.string.color_picker_hex),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            ColorChannelSlider("R", r) { r = it; updateHexFromRgb() }
            ColorChannelSlider("G", g) { g = it; updateHexFromRgb() }
            ColorChannelSlider("B", b) { b = it; updateHexFromRgb() }
            Text(
                text = stringResource(R.string.color_preview_format, "#${rgbHex()}"),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(text = stringResource(R.string.dialog_cancel), onClick = onDismiss)
                TextButton(
                    text = stringResource(R.string.common_save),
                    onClick = { if (validHex) onConfirm(Color(r, g, b)) }
                )
            }
        }
    }
}

@Composable
private fun ColorChannelSlider(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.subtitle,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp)
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(0, 255)) },
            valueRange = 0f..255f,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value.toString(),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.widthIn(min = 34.dp),
            maxLines = 1,
            textAlign = TextAlign.End
        )
    }
}
