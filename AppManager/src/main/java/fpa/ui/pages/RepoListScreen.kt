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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import fpa.ui.components.SegmentedControl
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import `fun`.fpa.R
import `fun`.fpa.provider.IAppInfoProvider
import `fun`.fpa.repo.RepoCache
import `fun`.fpa.repo.RepoData
import fpa.ui.util.cachedAppIcon

private val repoTimeFormat: ThreadLocal<SimpleDateFormat> = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
}

private fun formatRepoTime(ms: Long): String {
    if (ms <= 0L) return "-"
    return repoTimeFormat.get()!!.format(Date(ms))
}

/** 模块仓库列表页（原来的 RepoAct）。 */
@Composable
fun RepoListScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val spacing = LocalUiSpacing.current
    val colors = MiuixTheme.colorScheme
    val modules = remember { mutableStateListOf<RepoData.ModuleInfo>() }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var dataRevision by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var sortByTime by remember { mutableStateOf(false) }
    var scopeFilter by remember { mutableStateOf<String?>(null) }
    var scopeFilterLabel by remember { mutableStateOf<String?>(null) }
    var appListModule by remember { mutableStateOf<RepoData.ModuleInfo?>(null) }
    var showScopeSheet by remember { mutableStateOf(false) }
    var scopeSheetCloseRequest by remember { mutableIntStateOf(0) }
    var scopeSheetCover by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(showScopeSheet) {
        if (!showScopeSheet) scopeSheetCover = 0f
    }

    LaunchedEffect(reloadKey) {
        loading = true
        errorMessage = null
        try {
            // 先展示磁盘/内存缓存，让页面立刻有内容
            val cached = withContext(Dispatchers.IO) { RepoCache.await(1500) }
            if (cached.isNotEmpty()) {
                modules.clear()
                modules.addAll(cached)
                syncModuleCache(modules)
                dataRevision += 1
            }
            // 再拉取最新仓库；失败时保留缓存并给出错误提示
            val fresh = withContext(Dispatchers.IO) { RepoCache.refresh(context) }
            if (fresh.isNotEmpty()) {
                modules.clear()
                modules.addAll(fresh)
                syncModuleCache(modules)
                dataRevision += 1
                // RepoCache 在刷新失败时会回退返回旧缓存，此时 lastError 仍非空，界面要继续给出错误/重试入口
                errorMessage = RepoCache.getLastError()?.takeIf { it.isNotBlank() }
            } else if (modules.isEmpty()) {
                errorMessage = RepoCache.getLastError()?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.repo_load_failed)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (modules.isEmpty()) {
                errorMessage = RepoCache.getLastError()?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.repo_load_failed)
            }
        } finally {
            loading = false
        }
    }

    val keyword = query.trim().lowercase()
    val filtered by remember(keyword, sortByTime, scopeFilter) {
        derivedStateOf {
            modules.filter { info ->
                val matchQuery = keyword.isEmpty() ||
                    info.pkg.orEmpty().lowercase().contains(keyword) ||
                    info.desc.orEmpty().lowercase().contains(keyword) ||
                    info.summary.orEmpty().lowercase().contains(keyword) ||
                    info.author.orEmpty().lowercase().contains(keyword)
                val matchScope = scopeFilter.isNullOrEmpty() || info.full_avail_apps.orEmpty().contains(scopeFilter)
                matchQuery && matchScope
            }.sortedWith(
                if (sortByTime) {
                    compareByDescending<RepoData.ModuleInfo> { it.new_version_time }
                } else {
                    compareByDescending<RepoData.ModuleInfo> { it.avail_apps.orEmpty().size }
                        .thenByDescending { it.new_version_time }
                }
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = -size.width * 0.30f * scopeSheetCover
                }
        ) {
            FpaPage(
                title = stringResource(R.string.repo_title),
                subtitle = stringResource(R.string.repo_subtitle_count_format, filtered.size, modules.size),
                onBack = onBack
            ) {
                val accent = LocalAccentColor.current
                val listBackdrop = rememberLayerBackdrop()
                var glassReady by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    delay(280)
                    glassReady = true
                }
                var barHeightPx by remember { mutableIntStateOf(0) }
                val barHeight = with(LocalDensity.current) { barHeightPx.toDp() }
                val listTopPadding = if (barHeightPx > 0) barHeight + 12.dp else 64.dp
                val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (glassReady) Modifier.layerBackdrop(listBackdrop) else Modifier)
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = spacing.horizontal,
                                end = spacing.horizontal,
                                top = listTopPadding,
                                bottom = bottomInset + 24.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(spacing.listGap)
                        ) {
                            item(key = "repo_search") {
                                TextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = stringResource(R.string.repo_search_hint),
                                    singleLine = true
                                )
                            }
                            if (loading && modules.isNotEmpty()) {
                                item(key = "repo_refreshing") {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.dp)
                                    )
                                }
                            }
                            val err = errorMessage
                            if (err != null && !loading) {
                                item(key = "repo_error") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = if (modules.isEmpty()) 48.dp else 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = stringResource(R.string.repo_load_failed),
                                            style = MiuixTheme.textStyles.body2,
                                            color = colors.onSurfaceVariantSummary
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        TextButton(
                                            text = stringResource(R.string.common_refresh),
                                            onClick = { reloadKey += 1 }
                                        )
                                    }
                                }
                            }
                            if (filtered.isEmpty()) {
                                if (loading) {
                                    item(key = "repo_loading") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 72.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 24.dp)
                                            )
                                            Spacer(Modifier.height(12.dp))
                                            Text(
                                                text = stringResource(R.string.repo_loading),
                                                style = MiuixTheme.textStyles.body2,
                                                color = colors.onSurfaceVariantSummary
                                            )
                                        }
                                    }
                                } else if (errorMessage == null) {
                                    item(key = "repo_empty") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 72.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = stringResource(R.string.repo_empty),
                                                style = MiuixTheme.textStyles.body2,
                                                color = colors.onSurfaceVariantSummary
                                            )
                                        }
                                    }
                                }
                            } else {
                                items(
                                    items = filtered,
                                    key = { info -> info.pkg }
                                ) { info ->
                                    RepoModuleCard(
                                        info = info,
                                        onClick = {
                                            if (!info.pkg.isNullOrEmpty()) {
                                                RepoItemAct.sModuleCache[info.pkg] = info
                                                RepoItemAct.start(context, info.pkg)
                                            }
                                        },
                                        onShowApps = { appListModule = info }
                                    )
                                }
                            }
                        }
                    }

                    val filter = scopeFilter
                    val filterActive = !filter.isNullOrEmpty()
                    FpaFloatingGlassBar(
                        backdrop = listBackdrop,
                        enabled = glassReady,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = spacing.horizontal)
                            .onSizeChanged { barHeightPx = it.height }
                    ) {
                        SegmentedControl(
                            options = listOf(
                                stringResource(R.string.repo_sort_default),
                                stringResource(R.string.repo_sort_updated)
                            ),
                            selectedIndex = if (sortByTime) 1 else 0,
                            onSelect = { sortByTime = it == 1 },
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    if (filterActive) accent.copy(alpha = 0.16f)
                                    else colors.surfaceContainerHigh.copy(alpha = 0.55f)
                                )
                                .clickable { showScopeSheet = true }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (filterActive) scopeFilterLabel ?: filter.orEmpty() else stringResource(R.string.repo_filter_by_app),
                                style = MiuixTheme.textStyles.footnote2,
                                color = if (filterActive) accent else colors.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                // 未筛选时给本地化文案完整宽度；已选应用名可能很长，左侧排序胶囊优先，名称最多占 96dp。
                                modifier = if (filterActive) Modifier.widthIn(max = 96.dp) else Modifier
                            )
                        }
                        if (filterActive) {
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        scopeFilter = null
                                        scopeFilterLabel = null
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "×",
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = colors.onSurfaceVariantSummary
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showScopeSheet) {
            FpaSheet(
                title = stringResource(R.string.repo_filter_by_app),
                onClose = {
                    showScopeSheet = false
                    scopeSheetCloseRequest = 0
                },
                pageSlide = true,
                closeRequest = scopeSheetCloseRequest,
                onCoverProgress = { scopeSheetCover = it }
            ) {
                RepoScopeFilterSheet(
                    modules = modules,
                    dataRevision = dataRevision,
                    current = scopeFilter,
                    currentLabel = scopeFilterLabel,
                    onPick = { pkg, label ->
                        scopeFilter = pkg
                        scopeFilterLabel = label
                        scopeSheetCloseRequest += 1
                    },
                    onClear = {
                        scopeFilter = null
                        scopeFilterLabel = null
                        scopeSheetCloseRequest += 1
                    }
                )
            }
        }

        val target = appListModule
        if (target != null) {
            FpaSheet(
                title = stringResource(R.string.repo_apps_sheet_title),
                subtitle = if (target.desc.isNullOrEmpty()) target.pkg.orEmpty() else target.desc,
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
        if (!info.pkg.isNullOrEmpty()) {
            RepoItemAct.sModuleCache[info.pkg] = info
        }
    }
}

@Composable
private fun RepoModuleCard(info: RepoData.ModuleInfo, onClick: () -> Unit, onShowApps: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val moduleName = if (info.desc.isNullOrEmpty()) info.pkg.orEmpty() else info.desc
    val apiValues = ArrayList<String>(2)
    if (info.xplspmax > 0) apiValues.add(info.xplspmax.toString())
    if (info.xplegacymax > 0) apiValues.add(info.xplegacymax.toString())
    val title = if (apiValues.isEmpty()) moduleName else "$moduleName（API ${apiValues.joinToString(",")}）"
    val fullScopes = info.full_avail_apps.orEmpty()
    val systemScoped = fullScopes.contains("android") ||
        fullScopes.contains("system") ||
        fullScopes.contains("com.android.systemui")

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
                text = info.pkg.orEmpty(),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.repo_applicable_count_format, info.avail_apps.orEmpty().size),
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
                text = stringResource(
                    R.string.repo_latest_format,
                    info.new_version_name.orEmpty(),
                    formatRepoTime(info.new_version_time)
                ),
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
    dataRevision: Int,
    current: String?,
    currentLabel: String?,
    onPick: (String, String) -> Unit,
    onClear: () -> Unit
) {
    val context = LocalContext.current
    val spacing = LocalUiSpacing.current
    val colors = MiuixTheme.colorScheme
    var rows by remember { mutableStateOf<List<ScopeFilterRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    LaunchedEffect(dataRevision) {
        loading = true
        val snapshot = modules.toList()
        rows = withContext(Dispatchers.IO) {
            val result = ArrayList<ScopeFilterRow>()
            try {
                val counts = HashMap<String, Int>()
                for (info in snapshot) {
                    val scopes = info.full_avail_apps.orEmpty()
                    for (scope in scopes) {
                        counts[scope] = (counts[scope] ?: 0) + 1
                    }
                }
                val provider = IAppInfoProvider.checkAndGetProvider(context)
                val pkgs = provider.queryAllAppInfo() ?: emptyList()
                for (pkg in pkgs) {
                    if (pkg == null || pkg.isSystemApp) continue
                    val pkgName = pkg.packageName ?: continue
                    val count = counts[pkgName] ?: 0
                    if (count > 0) {
                        val icon = try {
                            cachedAppIcon("$pkgName#${pkg.versionCode}") {
                                provider.getAppIconByPackageName(pkgName)
                            }
                        } catch (t: Throwable) {
                            null
                        }
                        result.add(
                            ScopeFilterRow(
                                packageName = pkgName,
                                label = pkg.name ?: pkgName,
                                version = "${pkg.versionName} (${pkg.versionCode})",
                                moduleCount = count,
                                icon = icon
                            )
                        )
                    }
                }
                val collator = Collator.getInstance()
                result.sortWith { a, b -> collator.compare(a.label, b.label) }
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
            val currentText = when {
                current.isNullOrEmpty() -> stringResource(R.string.repo_filter_unset)
                !currentLabel.isNullOrEmpty() -> stringResource(R.string.repo_filter_current_format, currentLabel)
                else -> stringResource(R.string.repo_filter_current_format, current ?: "")
            }
            Text(
                text = currentText,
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
        val filteredRows = remember(rows, searchQuery) {
            val q = searchQuery.trim()
            if (q.isEmpty()) rows
            else rows.filter { row ->
                row.label.contains(q, ignoreCase = true) ||
                    row.packageName.contains(q, ignoreCase = true)
            }
        }
        TextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.horizontal, vertical = 4.dp),
            label = stringResource(R.string.repo_filter_search_hint),
            singleLine = true,
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    TextButton(
                        text = stringResource(R.string.common_clear),
                        onClick = { searchQuery = ""
                        }
                    )
                }
            } else null
        )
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
            if (filteredRows.isEmpty() && rows.isNotEmpty() && !loading) {
                item(key = "scope-filter-empty") {
                    Text(
                        text = stringResource(R.string.repo_filter_no_match),
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceVariantSummary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.horizontal, vertical = 24.dp)
                    )
                }
            }
            items(items = filteredRows, key = { it.packageName }) { row ->
                SimpleAppRow(
                    label = row.label,
                    packageName = row.packageName,
                    version = row.version,
                    trailing = stringResource(R.string.repo_module_count_format, row.moduleCount),
                    icon = row.icon,
                    onClick = { onPick(row.packageName, row.label) }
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
                val installed = provider.queryAllAppInfo().orEmpty()
                    .filterNotNull()
                    .associateBy { it.packageName ?: "" }
                val availScopes = info.avail_apps.orEmpty()
                val availSet = availScopes.toHashSet()
                for (pkg in availScopes) {
                    val app = installed[pkg] ?: continue
                    val icon = try {
                        cachedAppIcon("$pkg#${app.versionCode}") {
                            provider.getAppIconByPackageName(pkg)
                        }
                    } catch (t: Throwable) {
                        null
                    }
                    result.add(
                        ApplicableRow(
                            label = app.name ?: pkg,
                            packageName = pkg,
                            version = "${app.versionName} (${app.versionCode})",
                            icon = icon
                        )
                    )
                }
                for (pkg in info.full_avail_apps.orEmpty()) {
                    if (!availSet.contains(pkg)) {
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
        itemsIndexed(
            items = rows,
            key = { index, row -> "${row.packageName}#$index" }
        ) { _, row ->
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
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 110.dp)
                )
            }
        }
    }
}
