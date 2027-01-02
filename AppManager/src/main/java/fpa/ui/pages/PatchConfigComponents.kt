package fpa.ui.pages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fpa.ui.theme.LocalAccentColor
import `fun`.fpa.R
import `fun`.fpa.patcher.AppPatchHandler
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 带标题与提示的配置分组卡片。 */
@Composable
internal fun SettingsSectionCard(
    title: Int,
    hint: Int,
    content: @Composable () -> Unit
) {
    val colors = MiuixTheme.colorScheme
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = stringResource(title),
                style = MiuixTheme.textStyles.title4,
                color = colors.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(hint),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

/** 可点击的一行设置项：左侧名称，右侧当前值与箭头。 */
@Composable
internal fun ValueRow(label: String, value: String, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.footnote1,
            color = LocalAccentColor.current,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.dp)
        )
        Icon(
            painter = painterResource(R.drawable.icon_chevron_right),
            contentDescription = null,
            modifier = Modifier
                .padding(start = 4.dp)
                .size(18.dp),
            tint = colors.onSurfaceVariantSummary
        )
    }
}

/** Patch 进度浮层里的单个阶段卡片。 */
@Composable
internal fun StageCard(stage: PatchStage) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val statusLabel = when (stage.status) {
        AppPatchHandler.STAGE_STATUS_RUNNING -> context.getString(R.string.patch_progress_status_running)
        AppPatchHandler.STAGE_STATUS_SUCCESS -> context.getString(R.string.patch_progress_status_success)
        AppPatchHandler.STAGE_STATUS_FAILED -> context.getString(R.string.patch_progress_status_failed)
        else -> context.getString(R.string.patch_progress_status_pending)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stage.title,
                    style = MiuixTheme.textStyles.subtitle,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = statusLabel,
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (stage.status == AppPatchHandler.STAGE_STATUS_FAILED) colors.error else colors.onSurfaceVariantSummary
                )
            }
            when (stage.status) {
                AppPatchHandler.STAGE_STATUS_RUNNING -> LinearProgressIndicator(modifier = Modifier.width(56.dp))
                AppPatchHandler.STAGE_STATUS_SUCCESS -> Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = accent
                )
                AppPatchHandler.STAGE_STATUS_FAILED -> Text(
                    text = "✕",
                    style = MiuixTheme.textStyles.title4,
                    color = colors.error
                )
            }
        }
    }
}
