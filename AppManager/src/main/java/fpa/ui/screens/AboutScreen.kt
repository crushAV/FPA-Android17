package fpa.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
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
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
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

/** 作者条目：首字母头像 + 名字 + 角色 + 可选联系方式（url 打开链接，qq 直接跳到对应 QQ 号）。*/
private data class AuthorEntry(
    val name: String,
    val initial: String,
    val role: String,
    val detail: String? = null,
    val url: String? = null,
    val qq: String? = null
)

private val authors = listOf(
    AuthorEntry(
        name = "wxichen",
        initial = "W",
        role = "上游作者 · FPA-Android17",
        detail = "github.com/wxichen/FPA-Android17",
        url = "https://github.com/wxichen/FPA-Android17"
    ),
    AuthorEntry(
        name = "crushAV",
        initial = "C",
        role = "Android 17 分支维护",
        detail = "github.com/crushAV",
        url = "https://github.com/crushAV"
    ),
    AuthorEntry(
        name = "𝓕𝓵𝓾𝓽𝓽𝓮𝓻",
        initial = "𝓕",
        role = "作者 · 界面与引擎",
        detail = "QQ 180132763",
        qq = "180132763"
    )
)

@Composable
fun AboutScreen(actions: fpa.ui.MainActions) {
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val accent = LocalAccentColor.current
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
                .padding(start = spacing.horizontal, end = spacing.horizontal, top = 6.dp, bottom = bottomInset + 112.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.gap)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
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
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FeatureChip("免 Root", accent = accent)
                        FeatureChip("Android 17", accent = accent)
                        FeatureChip("Liquid Glass", accent = accent)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "插桩式 Xposed 框架：把框架直接编进目标 APK，无需 root 与 LSPosed 环境，安装即用。四套过签引擎（FPA · NPatch · XPatch · GOTBinder）任选其一，LSPlant 与 Pine 双内核按需切换。",
                        style = MiuixTheme.textStyles.body2,
                        color = colors.onSurfaceVariantSummary
                    )
                }
            }

            SectionTitle("作者")
            Card(modifier = Modifier.fillMaxWidth()) {
                authors.forEach { author ->
                    val qq = author.qq
                    val url = author.url
                    AuthorRow(
                        author = author,
                        accent = accent,
                        onClick = when {
                            qq != null -> ({ actions.openQq(qq) })
                            url != null -> ({ actions.openLink(url) })
                            else -> null
                        }
                    )
                }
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
                            tint = accent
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
                            tint = accent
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
                            tint = accent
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
private fun FeatureChip(text: String, accent: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.18f))
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote2,
            color = accent
        )
    }
}

@Composable
private fun AuthorRow(author: AuthorEntry, accent: Color, onClick: (() -> Unit)?) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(accent, accent.copy(alpha = 0.62f))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = author.initial,
                style = MiuixTheme.textStyles.title4,
                color = Color.White
            )
        }
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = author.name,
                style = MiuixTheme.textStyles.title4,
                color = colors.onSurface
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = author.role,
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            if (author.detail != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = author.detail,
                    style = MiuixTheme.textStyles.footnote2,
                    color = accent
                )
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
