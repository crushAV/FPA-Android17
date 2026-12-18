package `fun`.fpa.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 「添加应用」弹窗：已安装应用 / 本地 APK 文件两条入口。
 */
@Composable
fun AddAppDialog(
    onDismiss: () -> Unit,
    onPickInstalled: () -> Unit,
    onPickApkFile: () -> Unit,
) {
    WindowDialog(
        title = "添加应用",
        summary = "选择要注入 FPA 的目标应用",
        show = true,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            Card {
                Column {
                    Entry(
                        title = "从已安装应用选择",
                        summary = "直接读取本机已安装应用，含多用户",
                        icon = Icons.Rounded.PhoneAndroid,
                        onClick = onPickInstalled,
                    )
                    HorizontalDivider()
                    Entry(
                        title = "选择 APK 文件",
                        summary = "支持从文件管理器或下载目录选取",
                        icon = Icons.Rounded.Description,
                        onClick = onPickApkFile,
                    )
                }
            }
        }
    }
}

@Composable
private fun Entry(
    title: String,
    summary: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = title,
        summary = summary,
        startAction = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 16.dp),
            )
        },
        onClick = onClick,
    )
}