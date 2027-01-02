package fpa.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import `fun`.fpa.BuildConfig
import `fun`.fpa.R
import androidx.compose.ui.res.stringResource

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

/** 作者条目：头像 + 名字 + 角色 + 联系方式入口（GitHub / QQ 各自一个按钮）。*/
private data class AuthorEntry(
    val name: String,
    val avatar: Int,
    val role: Int,
    val detail: String? = null,
    val url: String? = null,
    val qq: String? = null
)

private val authors = listOf(
    AuthorEntry(
        name = "wxichen",
        avatar = R.drawable.ic_author_wxichen,
        role = R.string.about_role_upstream,
        detail = "github.com/wxichen/FPA-Android17",
        url = "https://github.com/wxichen/FPA-Android17"
    ),
    AuthorEntry(
        name = "𝓕𝓵𝓾𝓽𝓽𝓮𝓻",
        avatar = R.drawable.ic_author_flutter,
        role = R.string.about_role_author_maintainer,
        detail = "github.com/crushAV · QQ 180132763",
        url = "https://github.com/crushAV",
        qq = "180132763"
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutScreen(actions: fpa.ui.MainActions) {
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val accent = LocalAccentColor.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var showLicenses by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = stringResource(R.string.tab_about),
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
                                text = stringResource(R.string.about_version_format, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                                style = MiuixTheme.textStyles.footnote1,
                                color = colors.onSurfaceVariantSummary
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FeatureChip(stringResource(R.string.about_chip_no_root), accent = accent)
                        FeatureChip("Android 17", accent = accent)
                        FeatureChip("Liquid Glass", accent = accent)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.about_description),
                        style = MiuixTheme.textStyles.body2,
                        color = colors.onSurfaceVariantSummary
                    )
                }
            }

            SectionTitle(stringResource(R.string.about_section_authors))
            Card(modifier = Modifier.fillMaxWidth()) {
                authors.forEach { author ->
                    AuthorRow(
                        author = author,
                        accent = accent,
                        onOpenUrl = author.url?.let { url -> { actions.openLink(url) } },
                        onOpenQq = author.qq?.let { qq -> { actions.openQq(qq) } }
                    )
                }
            }

            SectionTitle(stringResource(R.string.about_section_community))
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.about_join_channel),
                    summary = "Telegram · @QToolCI",
                    startAction = {
                        Image(
                            painter = painterResource(R.drawable.ic_group_telegram),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                    },
                    onClick = { actions.openLink("https://t.me/QToolCI") }
                )
            }

            SectionTitle(stringResource(R.string.about_section_open_source))
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.about_licenses_entry),
                    summary = "Miuix · Backdrop (Android Liquid Glass) · Shapes",
                    startAction = {
                        Image(
                            painter = painterResource(R.drawable.ic_opensource_license),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                    },
                    onClick = { showLicenses = true }
                )
            }
            Text(
                text = stringResource(R.string.about_ui_note),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            SectionTitle(stringResource(R.string.about_section_build))
            Card(modifier = Modifier.fillMaxWidth()) {
                InfoRow(label = stringResource(R.string.about_build_version_name), value = BuildConfig.VERSION_NAME)
                InfoRow(label = stringResource(R.string.about_build_version_code), value = BuildConfig.VERSION_CODE.toString())
                InfoRow(label = stringResource(R.string.about_build_nonce), value = BuildConfig.BUILD_NONCE)
                InfoRow(label = stringResource(R.string.about_build_target), value = "Android 17 (API 37)")
                InfoRow(label = stringResource(R.string.about_build_ui_stack), value = "Miuix Compose + Liquid Glass")
            }
        }
    }

    if (showLicenses) {
        WindowDialog(
            show = true,
            title = stringResource(R.string.about_licenses_dialog_title),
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
                        text = stringResource(R.string.common_got_it),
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
private fun AuthorRow(
    author: AuthorEntry,
    accent: Color,
    onOpenUrl: (() -> Unit)?,
    onOpenQq: (() -> Unit)?
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(author.avatar),
            contentDescription = null,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
        )
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = author.name,
                style = MiuixTheme.textStyles.title4,
                color = colors.onSurface
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(author.role),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            if (author.detail != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = author.detail,
                    style = MiuixTheme.textStyles.footnote2,
                    color = accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (onOpenUrl != null || onOpenQq != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onOpenUrl != null) {
                    ActionChip(label = "GitHub", accent = accent, onClick = onOpenUrl)
                }
                if (onOpenQq != null) {
                    ActionChip(label = "QQ", accent = accent, onClick = onOpenQq)
                }
            }
        }
    }
}

@Composable
private fun ActionChip(label: String, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = accent
        )
    }
}

@Composable
private fun LicenseRow(entry: LicenseEntry, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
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
            text = stringResource(R.string.about_license_line_format, entry.license),
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurface
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.about_source_line_format, entry.url),
            style = MiuixTheme.textStyles.body2,
            color = accent,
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
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1.35f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End
        )
    }
}
