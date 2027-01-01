package fpa.ui.pages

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fpa.ui.components.SectionHeader
import fpa.ui.components.SegmentedControl
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.repo.RepoCache
import `fun`.fpa.repo.RepoData
import `fun`.fpa.provider.IAppInfoProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.res.stringResource
import `fun`.fpa.R

private val repoTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

private fun formatRepoTime(ms: Long): String = repoTimeFormat.format(Date(ms))

/** 模块仓库列表页（原来的 RepoAct）。 */
@Composable
fun RepoListScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val spacing = LocalUiSpacing.current
    val colors = MiuixTheme.colorScheme
    val modules = remember { mutableStateListOf<RepoData.ModuleInfo>() }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var sortByTime by remember { mutableStateOf(false) }
    var scopeFilter by remember { mutableStateOf<String?>(null) }
    var appListModule by remember { mutableStateOf<RepoData.ModuleInfo?>(null) }
    var showScopeSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val cached = withContext(Dispatchers.IO) { RepoCache.await(1500) }
        if (cached.isNotEmpty()) {
            modules.clear()
            modules.addAll(cached)
            syncModuleCache(modules)
            loading = false
        }
        val fresh = withContext(Dispatchers.IO) { RepoCache.refresh(context) }
        if (fresh.isNotEmpty()) {
            modules.clear()
            modules.addAll(fresh)
            syncModuleCache(modules)
        }
        loading = false
    }

    val keyword = query.trim().lowercase()
    val filtered = modules.filter { info ->
        val matchQuery = keyword.isEmpty() ||
            info.pkg.lowercase().contains(keyword) ||
            info.desc.lowercase().contains(keyword) ||
            info.summary.lowercase().contains(keyword) ||
            info.author.lowercase().contains(keyword)
        val matchScope = scopeFilter.isNullOrEmpty() || info.full_avail_apps.contains(scopeFilter)
        matchQuery && matchScope
    }.sortedWith(
        if (sortByTime) {
            compareByDescending<RepoData.ModuleInfo> { it.new_version_time }
        } else {
            compareByDescending<RepoData.ModuleInfo> { it.avail_apps.size }
                .thenByDescending { it.new_version_time }
        }
    )

    Box(modifier = Modifier.fillMaxSize()) {
        FpaPage(
            title = stringResource(R.string.repo_title),
            subtitle = stringResource(R.string.repo_subtitle_count_format, filtered.size, modules.size),
            onBack = onBack
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.horizontal)
            ) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.repo_search_hint),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                SegmentedControl(
                    options = listOf(
                        stringResource(R.string.repo_sort_default),
                        stringResource(R.string.repo_sort_updated)
                    ),
                    selectedIndex = if (sortByTime) 1 else 0,
                    onSelect = { sortByTime = it == 1 }
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val filter = scopeFilter
                    Text(
                        text = if (filter.isNullOrEmpty()) stringResource(R.string.repo_filter_by_app) else stringResource(R.string.repo_filter_active_format, filter ?: ""),
                        style = MiuixTheme.textStyles.footnote1,
                        color = if (filter.isNullOrEmpty()) colors.onSurfaceVariantSummary else LocalAccentColor.current,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!filter.isNullOrEmpty()) {
                        TextButton(text = stringResource(R.string.common_clear), onClick = { scopeFilter = null })
                    }
                    TextButton(text = stringResource(R.string.common_choose_app), onClick = { showScopeSheet = true })
                }
            }
            if (loading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.horizontal, vertical = 4.dp)
                )
            }
            val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomInset + 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (loading) stringResource(R.string.repo_loading) else stringResource(R.string.repo_empty),
                        style = MiuixTheme.textStyles.body2,
                        color = colors.onSurfaceVariantSummary
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = spacing.horizontal,
                        end = spacing.horizontal,
                        top = 6.dp,
                        bottom = bottomInset + 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.listGap)
                ) {
                    items(items = filtered, key = { it.pkg }) { info ->
                        RepoModuleCard(
                            info = info,
                            onClick = {
                                RepoItemAct.sModuleCache[info.pkg] = info
                                RepoItemAct.start(context, info.pkg)
                            },
                            onShowApps = { appListModule = info }
                        )
                    }
                }
            }
        }

        if (showScopeSheet) {
            FpaSheet(title = stringResource(R.string.repo_filter_by_app), onClose = { showScopeSheet = false }) {
                RepoScopeFilterSheet(
                    modules = modules,
                    current = scopeFilter,
                    onPick = {
                        scopeFilter = it
                        showScopeSheet = false
                    },
                    onClear = {
                        scopeFilter = null
                        showScopeSheet = false
                    }
                )
            }
        }

        val target = appListModule
        if (target != null) {
            FpaSheet(
                title = stringResource(R.string.repo_apps_sheet_title),
                subtitle = if (target.desc.isNullOrEmpty()) target.pkg else target.desc,
                onClose = { appListModule = null }
            ) {
                RepoApplicableAppsSheet(info = target)
            }
        }
    }
}

private fun syncModuleCache(modules: List<RepoData.ModuleInfo>) {
    RepoItemAct.sModuleCache.clear()
    for (info in modules) {
        RepoItemAct.sModuleCache[info.pkg] = info
    }
}

@Composable
private fun RepoModuleCard(info: RepoData.ModuleInfo, onClick: () -> Unit, onShowApps: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val moduleName = if (info.desc.isNullOrEmpty()) info.pkg else info.desc
    val apiValues = ArrayList<String>(2)
    if (info.xplspmax > 0) apiValues.add(info.xplspmax.toString())
    if (info.xplegacymax > 0) apiValues.add(info.xplegacymax.toString())
    val title = if (apiValues.isEmpty()) moduleName else "$moduleName（API ${apiValues.joinToString(",")}）"
    val systemScoped = info.full_avail_apps.contains("android") ||
        info.full_avail_apps.contains("system") ||
        info.full_avail_apps.contains("com.android.systemui")

    Card(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.subtitle,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = info.pkg,
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.repo_applicable_count_format, info.avail_apps.size),
                style = MiuixTheme.textStyles.footnote1,
                color = if (systemScoped) colors.primary else accent,
                modifier = Modifier.clickable(onClick = onShowApps)
            )
            if (systemScoped) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.repo_system_scope_warning),
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary
                )
            }
            if (!info.summary.isNullOrEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = info.summary,
                    style = MiuixTheme.textStyles.body2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.repo_latest_format, info.new_version_name, formatRepoTime(info.new_version_time)),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
        }
    }
}

/** 按适用应用筛选：列出本机非系统应用，每个应用聚合可用模块数量。 */
@Composable
private fun RepoScopeFilterSheet(
    modules: List<RepoData.ModuleInfo>,
    current: String?,
    onPick: (String) -> Unit,
    onClear: () -> Unit
) {
    val context = LocalContext.current
    val spacing = LocalUiSpacing.current
    val colors = MiuixTheme.colorScheme
    var rows by remember { mutableStateOf<List<ScopeFilterRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        rows = withContext(Dispatchers.IO) {
            val result = ArrayList<ScopeFilterRow>()
            try {
                val provider = IAppInfoProvider.checkAndGetProvider(context)
                val pkgs = provider.queryAllAppInfo()
                for (pkg in pkgs) {
                    if (pkg.isSystemApp) continue
                    var count = 0
                    for (info in modules) {
                        if (info.full_avail_apps.contains(pkg.packageName)) count++
                    }
                    if (count > 0) {
                        result.add(
                            ScopeFilterRow(
                                packageName = pkg.packageName,
                                label = pkg.name ?: pkg.packageName,
                                version = "${pkg.versionName} (${pkg.versionCode})",
                                moduleCount = count,
                                icon = drawableToImageBitmap(provider.getAppIconByPackageName(pkg.packageName))
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                // 读取应用列表失败时保持空列表
            }
            result
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.horizontal, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (current.isNullOrEmpty()) stringResource(R.string.repo_filter_unset) else stringResource(R.string.repo_filter_current_format, current ?: ""),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            TextButton(text = stringResource(R.string.repo_filter_clear), onClick = onClear)
        }
        if (loading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.horizontal)
            )
        }
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = spacing.horizontal,
                end = spacing.horizontal,
                top = 4.dp,
                bottom = bottomInset + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.listGap)
        ) {
            items(items = rows, key = { it.packageName }) { row ->
                SimpleAppRow(
                    label = row.label,
                    packageName = row.packageName,
                    version = row.version,
                    trailing = stringResource(R.string.repo_module_count_format, row.moduleCount),
                    icon = row.icon,
                    onClick = { onPick(row.packageName) }
                )
            }
        }
    }
}

private data class ScopeFilterRow(
    val packageName: String,
    val label: String,
    val version: String,
    val moduleCount: Int,
    val icon: androidx.compose.ui.graphics.ImageBitmap?
)

/** 适用应用列表：已安装的显示图标与版本，未安装的只列包名。 */
@Composable
private fun RepoApplicableAppsSheet(info: RepoData.ModuleInfo) {
    val context = LocalContext.current
    val spacing = LocalUiSpacing.current
    var rows by remember { mutableStateOf<List<ApplicableRow>>(emptyList()) }

    LaunchedEffect(info.pkg) {
        rows = withContext(Dispatchers.IO) {
            val result = ArrayList<ApplicableRow>()
            try {
                val provider = IAppInfoProvider.checkAndGetProvider(context)
                for (pkg in info.avail_apps) {
                    val app = provider.queryAppInfoByPackageName(pkg) ?: continue
                    result.add(
                        ApplicableRow(
                            label = app.name ?: pkg,
                            packageName = pkg,
                            version = "${app.versionName} (${app.versionCode})",
                            icon = drawableToImageBitmap(provider.getAppIconByPackageName(pkg))
                        )
                    )
                }
                for (pkg in info.full_avail_apps) {
                    if (!info.avail_apps.contains(pkg)) {
                        result.add(
                            ApplicableRow(
                                label = context.getString(R.string.repo_app_not_installed_format, pkg),
                                packageName = pkg,
                                version = "",
                                icon = null
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                // 查询失败时展示空列表
            }
            result
        }
    }

    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = spacing.horizontal,
            end = spacing.horizontal,
            top = 4.dp,
            bottom = bottomInset + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.listGap)
    ) {
        items(items = rows, key = { it.packageName + it.label }) { row ->
            SimpleAppRow(
                label = row.label,
                packageName = row.packageName,
                version = row.version,
                trailing = null,
                icon = row.icon,
                onClick = null
            )
        }
    }
}

private data class ApplicableRow(
    val label: String,
    val packageName: String,
    val version: String,
    val icon: androidx.compose.ui.graphics.ImageBitmap?
)

/** 通用应用行：图标 + 名称 + 包名/版本 + 可选右侧说明。 */
@Composable
fun SimpleAppRow(
    label: String,
    packageName: String,
    version: String,
    trailing: String?,
    icon: androidx.compose.ui.graphics.ImageBitmap?,
    onClick: (() -> Unit)?
) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    Card(modifier = Modifier.fillMaxWidth(), onClick = { onClick?.invoke() }) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                androidx.compose.foundation.Image(
                    bitmap = icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label.take(1),
                        style = MiuixTheme.textStyles.title3,
                        color = colors.onSecondaryContainer
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MiuixTheme.textStyles.subtitle,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = packageName,
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (version.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = version,
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!trailing.isNullOrEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = trailing,
                    style = MiuixTheme.textStyles.footnote2,
                    color = accent
                )
            }
        }
    }
}
