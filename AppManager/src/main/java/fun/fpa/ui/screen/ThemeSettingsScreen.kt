package `fun`.fpa.ui.screen

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.ui.theme.ThemeMode
import `fun`.fpa.ui.theme.ThemeSettings

/**
 * 「外观与主题」设置内容：主题模式 + Monet 动态取色。
 *
 * 只负责展示与回调，状态来自 ThemeViewModel，放在 WindowDialog 里使用。
 */
@Composable
fun ThemeSettingsContent(
    settings: ThemeSettings,
    onModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
) {
    val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "主题模式",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(start = 16.dp),
        )
        Card {
            Column {
                ModeRow("跟随系统", "随系统的深浅色自动切换", ThemeMode.SYSTEM, settings.mode, onModeChange)
                HorizontalDivider()
                ModeRow("浅色", "始终使用浅色外观", ThemeMode.LIGHT, settings.mode, onModeChange)
                HorizontalDivider()
                ModeRow("深色", "始终使用深色外观", ThemeMode.DARK, settings.mode, onModeChange)
            }
        }

        Text(
            text = "颜色",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(start = 16.dp),
        )
        Card {
            BasicComponent(
                title = "Monet 动态取色",
                summary = if (supportsDynamicColor) {
                    "跟随系统壁纸颜色（Android 12+）"
                } else {
                    "需要 Android 12 及以上版本"
                },
                endActions = {
                    Switch(
                        checked = settings.dynamicColor && supportsDynamicColor,
                        onCheckedChange = onDynamicColorChange,
                        enabled = supportsDynamicColor,
                    )
                },
            )
        }
    }
}

@Composable
private fun ModeRow(
    title: String,
    summary: String,
    mode: ThemeMode,
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
) {
    val isSelected = mode == selected
    BasicComponent(
        title = title,
        summary = summary,
        onClick = { onSelect(mode) },
        endActions = {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "已选中",
                    tint = MiuixTheme.colorScheme.primary,
                )
            }
        },
    )
}