package fpa.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.derivedStateOf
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
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import `fun`.fpa.BuildConfig
import `fun`.fpa.R
import fpa.ui.MainActions
import fpa.ui.MainUiState
import fpa.ui.PatchedAppItem

@Composable
fun AppsScreen(state: MainUiState, actions: MainActions) {
    val spacing = LocalUiSpacing.current
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var opsTarget by remember { mutableStateOf<PatchedAppItem?>(null) }

    val visibleApps by remember {
        derivedStateOf {
            val q = state.query.trim()
            if (q.isEmpty()) state.apps.toList()
            else state.apps.filter {
                it.appName.contains(q, ignoreCase = true) ||
                    it.packageName.contains(q, ignoreCase = true)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = "FPA",
            subtitle = "v${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${state.apps.size} 个应用",
            color = Color.Transparent,
            defaultWindowInsetsPadding = false,
            actions = {
                IconButton(onClick = actions.refresh) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = "刷新",
                        modifier = Modifier.size(24.dp),
                        tint = MiuixTheme.colorScheme.onSurface
                    )
                }
                IconButton(onClick = { showAddDialog = true }) {
                    Icon(
                        painter = painterResource(R.drawable.icon_add),
                        contentDescription = "添加应用",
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
            onValueChange = { state.query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            label = "搜索应用名或包名",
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
                    IconButton(
                        onClick = { state.query = "" },
                        modifier = Modifier.padding(end = 6.dp)
                    ) {
                        Text(
                            text = "清除",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.primary
                        )
                    }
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

        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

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
                        onClick = { actions.openScope(item) },
                        onLongClick = { opsTarget = item }
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        WindowDialog(
            show = true,
            title = "添加应用",
            summary = "选择要注入模块的目标应用",
            onDismissRequest = { showAddDialog = false }
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "从已安装应用选择",
                    summary = "读取本机已安装的应用并直接 Patch",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_tab_apps),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = MiuixTheme.colorScheme.primary
                        )
                    },
                    onClick = {
                        showAddDialog = false
                        actions.pickInstalledApp()
                    }
                )
                BasicComponent(
                    title = "选择 APK 文件",
                    summary = "从存储中选择一个 APK 进行离线 Patch",
                    startAction = {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).size(24.dp),
                            tint = MiuixTheme.colorScheme.primary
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
                    title = "DexOpt 优化",
                    summary = "需要 Shizuku 权限，可改善补丁应用的首次启动速度",
                    onClick = {
                        opsTarget = null
                        actions.dexOpt(target)
                    }
                )
                BasicComponent(
                    title = "查看运行日志",
                    summary = "查看补丁进程与模块加载日志",
                    onClick = {
                        opsTarget = null
                        actions.viewLog(target)
                    }
                )
                BasicComponent(
                    title = "重新 Patch",
                    summary = "保留模块作用域，重新生成补丁 APK",
                    onClick = {
                        opsTarget = null
                        actions.rePatch(target)
                    }
                )
            }
        }
    }
}

@Composable
private fun ShizukuStatusBar(state: MainUiState, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val connected = state.shizukuEnabled && state.shizukuGranted && state.shizukuConnected
    val text = when {
        !state.shizukuEnabled -> "Shizuku 未安装或未启用"
        !state.shizukuGranted -> "Shizuku 未授权 · 点击授权"
        state.shizukuConnected -> "Shizuku 已连接"
        else -> "Shizuku 已授权 · 正在连接"
    }
    val bg = if (connected) colors.primary.copy(alpha = 0.12f) else colors.secondaryContainer
    val fg = if (connected) colors.primary else colors.onSecondaryContainer
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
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
                color = fg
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
                text = "尚未授予所有文件访问权限",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onTertiaryContainer
            )
            Text(
                text = "点击前往授权，以便同步模块作用域与读取已 Patch 的应用",
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onTertiaryContainer.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
private fun AppCard(item: PatchedAppItem, onClick: () -> Unit, onLongClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Tag(text = item.coreLabel, background = colors.primary, alpha = 0.12f)
                    Tag(text = "补丁 ${item.patchVersionCode}", background = colors.tertiaryContainer, alpha = 1f, textColor = colors.onTertiaryContainer)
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
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 32.dp)
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(colors.primary.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_tab_apps),
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = colors.primary
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = when {
                isSearch -> "没有匹配的应用"
                loading -> "正在扫描已安装应用…"
                else -> "还没有 Patch 过的应用"
            },
            style = MiuixTheme.textStyles.title4,
            color = colors.onBackground
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = when {
                isSearch -> "试试更换关键词，或清空搜索条件"
                loading -> "首次扫描需要一点时间，请稍候"
                else -> "点击「添加应用」，选择要注入模块的 APK 或本机应用"
            },
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurfaceVariantSummary
        )
        if (!isSearch && !loading) {
            Spacer(Modifier.height(18.dp))
            Button(onClick = onAddClick) {
                Text(text = "添加应用", style = MiuixTheme.textStyles.button)
            }
        }
    }
}
