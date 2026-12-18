package `fun`.fpa.ui.screen

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VerifiedUser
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import `fun`.fpa.BuildConfig
import `fun`.fpa.ui.components.AddAppDialog
import `fun`.fpa.ui.model.AppItem
import `fun`.fpa.ui.model.HomeUiState

/**
 * 首页：已 Patch 应用列表 + 搜索 + 快捷入口（HyperOS 风格）。
 *
 * 列表用稳定 key 与 contentType，配合 animateItem 让增删有弹簧过渡；
 * 图标是数据层一次性解码的 ImageBitmap，滚动时不碰 PackageManager。
 */
@Composable
fun AppListScreen(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onQueryChange: (String) -> Unit,
    onAppClick: (AppItem) -> Unit,
    onAppLongClick: (AppItem) -> Unit,
    onAddInstalled: () -> Unit,
    onAddApkFile: () -> Unit,
    onOpenRepo: () -> Unit,
    onOpenUsers: () -> Unit,
    onOpenSignatures: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    var moreOpen by remember { mutableStateOf(false) }
    var addDialogOpen by rememberSaveable { mutableStateOf(false) }

    val visibleApps by remember(state.apps, state.query) {
        derivedStateOf { state.visibleApps }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "FPA",
                subtitle = "v${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} · ${state.apps.size} 个应用",
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新列表")
                    }
                    IconButton(onClick = onOpenTheme) {
                        Icon(Icons.Rounded.Palette, contentDescription = "外观与主题")
                    }
                    IconButton(onClick = { moreOpen = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "更多")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { addDialogOpen = true }) {
                Icon(Icons.Rounded.Add, contentDescription = "添加应用")
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            SearchField(query = state.query, onQueryChange = onQueryChange)

            // Shizuku 装了但没授权：扫描会走较慢的兜底路径，这里明确告诉用户原因
            if (state.shizukuEnabled && !state.shizukuGranted) {
                HintBanner(text = "Shizuku 已安装但尚未授权，授权后可加快扫描并读取更多应用信息")
            }

            if (state.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            when {
                state.error != null && state.apps.isEmpty() -> {
                    ErrorState(message = state.error.orEmpty(), onRetry = onRefresh)
                }
                !state.loading && visibleApps.isEmpty() -> {
                    EmptyState(
                        filtered = state.query.isNotBlank(),
                        onAdd = { addDialogOpen = true },
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = visibleApps,
                            key = { it.packageName },
                            contentType = { "app" },
                        ) { item ->
                            AppRow(
                                item = item,
                                modifier = Modifier.animateItem(
                                    fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    placementSpec = spring(
                                        stiffness = Spring.StiffnessMediumLow,
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                    ),
                                    fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                ),
                                onClick = { onAppClick(item) },
                                onLongClick = { onAppLongClick(item) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (addDialogOpen) {
        AddAppDialog(
            onDismiss = { addDialogOpen = false },
            onPickInstalled = { addDialogOpen = false; onAddInstalled() },
            onPickApkFile = { addDialogOpen = false; onAddApkFile() },
        )
    }

    if (moreOpen) {
        WindowDialog(
            title = "更多",
            show = moreOpen,
            onDismissRequest = { moreOpen = false },
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Card {
                    Column {
                        MenuRow(Icons.Rounded.Extension, "模块仓库", "浏览并安装 FPA 模块") {
                            moreOpen = false; onOpenRepo()
                        }
                        MenuRow(Icons.Rounded.ManageAccounts, "多用户管理", "为其他用户安装/更新补丁") {
                            moreOpen = false; onOpenUsers()
                        }
                        MenuRow(Icons.Rounded.VerifiedUser, "签名管理", "管理过签证书与签名配置") {
                            moreOpen = false; onOpenSignatures()
                        }
                        MenuRow(Icons.Rounded.Info, "关于", "版本信息与开源许可") {
                            moreOpen = false; onOpenAbout()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = title,
        summary = summary,
        startAction = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackground,
                modifier = Modifier.padding(end = 16.dp),
            )
        },
        onClick = onClick,
    )
}

/** 轻量提示条：不打断操作，用于把「为什么慢/为什么没数据」说清楚。 */
@Composable
private fun HintBanner(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MiuixTheme.colorScheme.tertiaryContainer.copy(alpha = 0.16f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        label = "搜索应用名或包名",
        singleLine = true,
        leadingIcon = {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                modifier = Modifier.padding(horizontal = 12.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.padding(end = 8.dp),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "清除")
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
}

@Composable
private fun AppRow(
    item: AppItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        onLongPress = onLongClick,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                val icon = item.icon
                if (icon != null) {
                    Image(
                        bitmap = icon,
                        contentDescription = null,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MiuixTheme.textStyles.subtitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${item.versionName} · ${item.packageName}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(8.dp))

            Pill(text = item.coreDesc, tint = MiuixTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp))
            Pill(text = "v${item.patchVersionCode}", tint = MiuixTheme.colorScheme.tertiaryContainer)
        }
    }
}

@Composable
private fun Pill(text: String, tint: Color) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote2,
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun EmptyState(filtered: Boolean, onAdd: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Apps,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MiuixTheme.colorScheme.primary.copy(alpha = 0.6f),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (filtered) "没有匹配的应用" else "还没有 Patch 过的应用",
                style = MiuixTheme.textStyles.title3,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (filtered) "换个关键词试试" else "点右下角按钮，选择已安装应用或 APK 文件",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            if (!filtered) {
                Spacer(Modifier.height(16.dp))
                Button(onClick = onAdd) {
                    Text("开始 Patch", style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}

@Composable
private fun ErrorState(message: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            Text("无法读取应用列表", style = MiuixTheme.textStyles.title3)
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRetry) {
                Text("重试", style = MiuixTheme.textStyles.button)
            }
        }
    }
}

/** 列表行式操作项（供底部操作面板复用）。 */
@Composable
internal fun ActionSheetItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = title,
        summary = subtitle,
        startAction = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackground,
                modifier = Modifier.padding(end = 16.dp),
            )
        },
        onClick = onClick,
    )
}