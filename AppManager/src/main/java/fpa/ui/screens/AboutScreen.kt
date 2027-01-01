package fpa.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import `fun`.fpa.BuildConfig
import `fun`.fpa.R

private data class LicenseEntry(val name: String, val license: String, val url: String)

private val openSourceLicenses = listOf(
    LicenseEntry(
        name = "Miuix",
        license = "Apache License 2.0",
        url = "https://github.com/compose-miuix-ui/miuix"
    ),
    LicenseEntry(
        name = "Backdrop (Android Liquid Glass)",
        license = "Apache License 2.0",
        url = "https://github.com/Kyant0/AndroidLiquidGlass"
    ),
    LicenseEntry(
        name = "Shapes",
        license = "MIT License",
        url = "https://github.com/Kyant0/AndroidLiquidGlass"
    )
)

@Composable
fun AboutScreen(actions: fpa.ui.MainActions) {
    val colors = MiuixTheme.colorScheme
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var showLicenses by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = "关于",
            subtitle = "FPA · Android 17",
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
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(R.drawable.app_icon),
                        contentDescription = null,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "FPA",
                            style = MiuixTheme.textStyles.title2,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.onSurfaceVariantSummary
                        )
                    }
                }
                Text(
                    text = "免 Root 的 Xposed 框架，适配 Android 17，支持 LSPlant 与 Pine 双内核以及 NPatch / XPatch 过签引擎。",
                    style = MiuixTheme.textStyles.body2,
                    color = colors.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                )
            }

            SectionTitle("官方社区")
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "加入官方频道",
                    summary = "Telegram · @QToolCI",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_tab_about),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = colors.primary
                        )
                    },
                    onClick = { actions.openLink("https://t.me/QToolCI") }
                )
                BasicComponent(
                    title = "加入 QQ 群",
                    summary = "群号 766234575",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_person),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = colors.primary
                        )
                    },
                    onClick = { actions.openLink("https://qm.qq.com/q/766234575") }
                )
            }

            SectionTitle("开放源代码")
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "开源许可公告",
                    summary = "Miuix · Backdrop (Android Liquid Glass) · Shapes",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_tab_about),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = colors.primary
                        )
                    },
                    onClick = { showLicenses = true }
                )
            }
            Text(
                text = "界面使用 Miuix Compose 构建，悬浮底栏基于 AndroidLiquidGlass 的 Backdrop 实时模糊与折射效果。",
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            SectionTitle("构建信息")
            Card(modifier = Modifier.fillMaxWidth()) {
                InfoRow(label = "版本名称", value = BuildConfig.VERSION_NAME)
                InfoRow(label = "版本号", value = BuildConfig.VERSION_CODE.toString())
                InfoRow(label = "构建标识", value = BuildConfig.BUILD_NONCE)
                InfoRow(label = "目标平台", value = "Android 17 (API 37)")
                InfoRow(label = "界面框架", value = "Miuix Compose + Liquid Glass")
            }
        }
    }

    if (showLicenses) {
        WindowDialog(
            show = true,
            title = "公告",
            onDismissRequest = { showLicenses = false }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                openSourceLicenses.forEach { entry ->
                    LicenseRow(entry = entry, onClick = { actions.openLink(entry.url) })
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        text = "我知道了",
                        onClick = { showLicenses = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun LicenseRow(entry: LicenseEntry, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp)
    ) {
        Text(
            text = entry.name,
            style = MiuixTheme.textStyles.title3,
            color = colors.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "•  协议：${entry.license}",
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurface
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "•  来源：${entry.url}",
            style = MiuixTheme.textStyles.body2,
            color = colors.primary,
            textDecoration = TextDecoration.Underline
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(start = 12.dp)
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface
        )
    }
}
