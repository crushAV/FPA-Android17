package fpa.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import `fun`.fpa.BuildConfig
import `fun`.fpa.R
import fpa.ui.MainActions
import fpa.ui.anim.fpaPressFeedback
import fpa.ui.pages.FpaMessageDialog
import fpa.ui.MainUiState
import fpa.ui.PatchedAppItem
import androidx.compose.ui.res.stringResource

@Composable
fun AppsScreen(state: MainUiState, actions: MainActions) {
    val spacing = LocalUiSpacing.current
    val accent = LocalAccentColor.current
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var opsTarget by remember { mutableStateOf<PatchedAppItem?>(null) }
    var uninstallTarget by remember { mutableStateOf<PatchedAppItem?>(null) }

    // MainUiState 现在是不可变快照：显式以 query/apps 为 key 重新过滤，避免 remember 捕获旧状态对象。
    val visibleApps = remember(state.query, state.apps) {
        val q = state.query.trim()
        if (q.isEmpty()) state.apps
        else state.apps.filter {
            it.appName.contains(q, ignoreCase = true) ||
                it.packageName.contains(q, ignoreCase = true)
        }
    }

    val refreshTexts = listOf(
        stringResource(R.string.refresh_pull_down),
        stringResource(R.string.refresh_release),
        stringResource(R.string.refresh_refreshing),
        stringResource(R.string.refresh_refreshed)
    )

    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(modifier = Modifier.fillMaxSize()) {
    PullToRefresh(
        isRefreshing = state.refreshing,
        onRefresh = actions.refresh,
        modifier = Modifier.fillMaxSize(),
        color = accent,
        refreshTexts = refreshTexts
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = "FPA",
            subtitle = stringResource(R.string.apps_subtitle_format, BuildConfig.VERSION_NAME, android.os.Build.VERSION.RELEASE, state.apps.size),
            color = Color.Transparent,
            defaultWindowInsetsPadding = false,
            actions = {
                IconButton(onClick = actions.refresh) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = stringResource(R.string.common_refresh),
                        modifier = Modifier.size(24.dp),
                        tint = MiuixTheme.colorScheme.onSurface
                    )
                }
                IconButton(onClick = actions.openHistory) {
                    Icon(
                        painter = painterResource(R.drawable.ic_history),
                        contentDescription = stringResource(R.string.patch_history_title),
                        modifier = Modifier.size(24.dp),
                        tint = MiuixTheme.colorScheme.onSurface
                    )
                }
            }
        )

        ShizukuStatusBar(state = state, onClick = actions.onShizukuClick)

        if (!state.allFilesGranted) {
            AllFilesBanner(onClick = actions.onOpenAllFilesSettings)
        }

        TextField(
            value = state.query,
            onValueChange = actions.updateQuery,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            label = stringResource(R.string.search_app_hint),
            singleLine = true,
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = null,
                    modifier = Modifier.padding(start = 14.dp, end = 8.dp).size(22.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            },
            trailingIcon = if (state.query.isNotEmpty()) {
                {
                    // 与仓库/模块搜索框保持一致：TextButton 让“清除/扫掉”等文案按内容自适应，不被固定 IconButton 裁切。
                    TextButton(
                        text = stringResource(R.string.common_clear),
                        onClick = { actions.updateQuery("") }
                    )
                }
            } else null
        )

        if (state.loading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        if (visibleApps.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = bottomInset + 92.dp),
                contentAlignment = Alignment.Center
            ) {
                EmptyApps(
                    isSearch = state.query.isNotBlank(),
                    loading = state.loading,
                    onAddClick = { showAddDialog = true }
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.horizontal,
                    end = spacing.horizontal,
                    top = 4.dp,
                    bottom = bottomInset + 112.dp
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.listGap)
            ) {
                items(items = visibleApps, key = { it.packageName }) { item ->
                    AppCard(
                        item = item,
                        modifier = Modifier.animateItem(),
                        onClick = { actions.openScope(item) },
                        onLongClick = { opsTarget = item }
                    )
                }
            }
        }
    }
    }

    // 添加应用改为右下角悬浮按钮（位于液态玻璃底栏上方，避开导航栏安全区）；
    // 右上角固定按钮改作“修补历史”入口，参考 XPatch 首页布局。
    Box(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 20.dp, bottom = bottomInset + 92.dp)
            .size(56.dp)
            .clip(CircleShape)
            .background(accent)
            .clickable { showAddDialog = true },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.icon_add),
            contentDescription = stringResource(R.string.apps_add),
            modifier = Modifier.size(26.dp),
            tint = Color.White
        )
    }
    }

    if (showAddDialog) {
        WindowDialog(
            show = true,
            title = stringResource(R.string.apps_add),
            summary = stringResource(R.string.apps_add_dialog_summary),
            onDismissRequest = { showAddDialog = false }
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.apps_add_from_installed),
                    summary = stringResource(R.string.apps_add_from_installed_summary),
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_tab_apps),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = accent
                        )
                    },
                    onClick = {
                        showAddDialog = false
                        actions.pickInstalledApp()
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.apps_add_pick_apk),
                    summary = stringResource(R.string.apps_add_pick_apk_summary),
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = accent
                        )
                    },
                    onClick = {
                        showAddDialog = false
                        actions.pickApkFile()
                    }
                )
            }
        }
    }

    val target = opsTarget
    if (target != null) {
        WindowDialog(
            show = true,
            title = target.appName,
            summary = target.packageName,
            onDismissRequest = { opsTarget = null }
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.apps_op_launch),
                    summary = stringResource(R.string.apps_op_launch_summary),
                    onClick = {
                        opsTarget = null
                        actions.launchApp(target)
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.apps_op_force_stop),
                    summary = stringResource(R.string.apps_op_force_stop_summary),
                    onClick = {
                        opsTarget = null
                        actions.forceStopApp(target)
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.apps_op_restart),
                    summary = stringResource(R.string.apps_op_restart_summary),
                    onClick = {
                        opsTarget = null
                        actions.restartApp(target)
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.apps_op_dexopt),
                    summary = stringResource(R.string.apps_op_dexopt_summary),
                    onClick = {
                        opsTarget = null
                        actions.dexOpt(target)
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.apps_op_view_log),
                    summary = stringResource(R.string.apps_op_view_log_summary),
                    onClick = {
                        opsTarget = null
                        actions.viewLog(target)
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.apps_op_repatch),
                    summary = stringResource(R.string.apps_op_repatch_summary),
                    onClick = {
                        opsTarget = null
                        actions.rePatch(target)
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.apps_op_uninstall),
                    summary = stringResource(R.string.apps_op_uninstall_summary),
                    onClick = {
                        opsTarget = null
                        uninstallTarget = target
                    }
                )
            }
        }
    }

    val pendingUninstall = uninstallTarget
    if (pendingUninstall != null) {
        FpaMessageDialog(
            title = stringResource(R.string.apps_op_uninstall),
            message = stringResource(R.string.apps_uninstall_confirm_message, pendingUninstall.appName),
            confirmText = stringResource(R.string.apps_op_uninstall),
            dismissText = stringResource(R.string.dialog_cancel),
            onConfirm = {
                uninstallTarget = null
                actions.uninstallApp(pendingUninstall)
            },
            onDismiss = { uninstallTarget = null }
        )
    }
}

@Composable
private fun ShizukuStatusBar(state: MainUiState, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val connected = state.shizukuEnabled && state.shizukuGranted && state.shizukuConnected
    val text = when {
        !state.shizukuEnabled -> stringResource(R.string.shizuku_status_not_installed)
        !state.shizukuGranted -> stringResource(R.string.shizuku_status_unauthorized)
        state.shizukuConnected -> stringResource(R.string.shizuku_status_connected)
        else -> stringResource(R.string.shizuku_status_connecting)
    }
    val bg = if (connected) accent.copy(alpha = 0.12f) else colors.secondaryContainer
    val fg = if (connected) accent else colors.onSecondaryContainer
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(CircleShape)
                .background(bg)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_shield),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = fg
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = text,
                style = MiuixTheme.textStyles.footnote1,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AllFilesBanner(onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.tertiaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_shield),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = colors.onTertiaryContainer
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.apps_all_files_banner_title),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onTertiaryContainer
            )
            Text(
                text = stringResource(R.string.apps_all_files_banner_summary),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onTertiaryContainer.copy(alpha = 0.8f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppCard(item: PatchedAppItem, modifier: Modifier = Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    Card(
        modifier = modifier.fillMaxWidth().fpaPressFeedback(),
        onClick = onClick,
        onLongPress = onLongClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (item.icon != null) {
                Image(
                    bitmap = item.icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(colors.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.appName.take(1),
                        style = MiuixTheme.textStyles.title2,
                        color = colors.onSecondaryContainer
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.appName,
                    style = MiuixTheme.textStyles.subtitle,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Tag(text = item.coreLabel, background = accent, alpha = 0.12f)
                    Tag(text = stringResource(R.string.apps_patch_tag_format, item.patchVersionCode), background = colors.tertiaryContainer, alpha = 1f, textColor = colors.onTertiaryContainer)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${item.versionName} (${item.versionCode}) · ${item.packageName}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                painter = painterResource(R.drawable.icon_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.onSurfaceVariantSummary
            )
        }
    }
}

@Composable
private fun Tag(text: String, background: Color, alpha: Float, textColor: Color = background) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(background.copy(alpha = if (alpha < 1f) alpha else 1f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote2,
            color = textColor
        )
    }
}

@Composable
private fun EmptyApps(isSearch: Boolean, loading: Boolean, onAddClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 32.dp)
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(accent.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_tab_apps),
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = accent
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = when {
                isSearch -> stringResource(R.string.empty_no_match)
                loading -> stringResource(R.string.apps_empty_loading_title)
                else -> stringResource(R.string.apps_empty_title)
            },
            style = MiuixTheme.textStyles.title4,
            color = colors.onBackground
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = when {
                isSearch -> stringResource(R.string.apps_empty_search_summary)
                loading -> stringResource(R.string.apps_empty_loading_summary)
                else -> stringResource(R.string.apps_empty_summary)
            },
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurfaceVariantSummary
        )
        if (!isSearch && !loading) {
            Spacer(Modifier.height(18.dp))
            Button(onClick = onAddClick) {
                Text(text = stringResource(R.string.apps_add), style = MiuixTheme.textStyles.button)
            }
        }
    }
}
