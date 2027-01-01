package fpa.ui.pages

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import fpa.ui.FpaActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.R
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.provider.IAppInfoProvider
import `fun`.fpa.scope.ModuleScopeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

private class ScopeRow(
    val app: IAppInfoProvider.AppInfo,
    val moduleInfo: AppHelper.ModuleAppInfo,
    val scope: ModuleScopeProvider.ModuleScopeInfo,
    val availableApiLevels: List<Int>,
    val icon: ImageBitmap?,
    enabled: Boolean,
    useApiLevel: Int
) {
    var enabled by mutableStateOf(enabled)
    var useApiLevel by mutableStateOf(useApiLevel)
}

private class ScopeLoadResult(
    val appLabel: String,
    val scope: ModuleScopeProvider.AppScopeInfo?,
    val rows: List<ScopeRow>?
)

/** 模块作用域页（原来的 ModuleScopeDialog）：为某个应用勾选模块作用域、选择模块 API 版本。 */
@Composable
fun ModuleScopeScreen(targetApp: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val spacing = LocalUiSpacing.current

    var title by remember { mutableStateOf("") }
    var scopeInfo by remember { mutableStateOf<ModuleScopeProvider.AppScopeInfo?>(null) }
    var rows by remember { mutableStateOf<List<ScopeRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var apiTarget by remember { mutableStateOf<ScopeRow?>(null) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(targetApp) {
        val loaded = withContext(Dispatchers.IO) {
            var appLabel = targetApp
            var scope: ModuleScopeProvider.AppScopeInfo? = null
            var result: List<ScopeRow>? = null
            try {
                val provider = IAppInfoProvider.checkAndGetProvider(context)
                appLabel = provider.queryAppInfoByPackageName(targetApp)?.name ?: targetApp
                val scopeInfoLoaded = ModuleScopeProvider.getAppScopeInfo(targetApp)
                val info = provider.queryAllAppInfo()
                val existingPkgs = HashSet<String>()
                for (app in info) existingPkgs.add(app.packageName)
                scopeInfoLoaded.scopes.keys.retainAll(existingPkgs)

                val rowsResult = ArrayList<ScopeRow>()
                for (app in info) {
                    val moduleInfo = try {
                        AppHelper.checkIsXposedModule(app)
                    } catch (t: Throwable) {
                        null
                    } ?: continue
                    val available = moduleInfo.getAvailableApiLevels()
                    val moduleScope = scopeInfoLoaded.scopes.getOrPut(app.packageName) {
                        val created = ModuleScopeProvider.ModuleScopeInfo()
                        created.globalEnable = false
                        created.packageName = app.packageName
                        created.apkPath = moduleInfo.apkPath
                        created.useApiLevel = moduleInfo.getDefaultUseApiLevel()
                        created
                    }
                    moduleScope.apkPath = moduleInfo.apkPath
                    moduleScope.useApiLevel = resolveUseApiLevel(
                        moduleScope.useApiLevel,
                        available,
                        moduleInfo.getDefaultUseApiLevel()
                    )
                    rowsResult.add(
                        ScopeRow(
                            app = app,
                            moduleInfo = moduleInfo,
                            scope = moduleScope,
                            availableApiLevels = available,
                            icon = drawableToImageBitmap(provider.getAppIconByPackageName(app.packageName)),
                            enabled = moduleScope.globalEnable,
                            useApiLevel = moduleScope.useApiLevel
                        )
                    )
                }
                ModuleScopeProvider.writeAppScope(targetApp, scopeInfoLoaded)
                scope = scopeInfoLoaded
                result = rowsResult
            } catch (t: Throwable) {
                Log.e("ModuleScopeScreen", "load scope failed", t)
            }
            ScopeLoadResult(appLabel, scope, result)
        }
        title = context.getString(R.string.module_scope_title_format, loaded.appLabel)
        val loadedRows = loaded.rows
        if (loadedRows != null) {
            scopeInfo = loaded.scope
            rows = loadedRows
        }
        loading = false
    }

    fun persist() {
        val sc = scopeInfo ?: return
        ModuleScopeProvider.writeAppScope(targetApp, sc)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FpaPage(
            title = title.ifEmpty { context.getString(R.string.module_scope_title_format, targetApp) },
            onBack = onBack
        ) {
            if (loading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.horizontal, vertical = 6.dp)
                )
            }
            val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            if (!loading && rows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomInset + 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = context.getString(R.string.module_scope_loading_modules),
                        style = MiuixTheme.textStyles.body2,
                        color = colors.onSurfaceVariantSummary
                    )
                }
            } else {
                if (!loading) {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.horizontal, vertical = 6.dp),
                        label = stringResource(R.string.module_scope_search_hint),
                        singleLine = true,
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = null,
                                modifier = Modifier.padding(start = 14.dp, end = 8.dp).size(22.dp),
                                tint = colors.onSurfaceVariantSummary
                            )
                        },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(
                                    onClick = { query = "" },
                                    modifier = Modifier.padding(end = 6.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.common_clear),
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = accent
                                    )
                                }
                            }
                        } else null
                    )
                }
                val trimmedQuery = query.trim()
                val visibleRows = if (trimmedQuery.isEmpty()) {
                    rows
                } else {
                    rows.filter {
                        (it.app.name ?: "").contains(trimmedQuery, ignoreCase = true) ||
                            it.app.packageName.contains(trimmedQuery, ignoreCase = true)
                    }
                }
                if (!loading && visibleRows.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = bottomInset + 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.empty_no_match),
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
                        items(items = visibleRows, key = { it.app.packageName }) { row ->
                            ScopeModuleCard(
                                row = row,
                                onToggle = { checked ->
                                    row.enabled = checked
                                    row.scope.globalEnable = checked
                                    persist()
                                },
                                onPickApi = { apiTarget = row },
                                onOpenModule = { launchSpecificActivityOrMain(context, row.app.packageName) }
                            )
                        }
                    }
                }
            }
        }

        val target = apiTarget
        if (target != null) {
            FpaActionListDialog(
                title = context.getString(
                    R.string.module_scope_choose_api_title_format,
                    target.app.name ?: target.app.packageName
                ),
                options = target.availableApiLevels.map { it.toString() },
                onSelect = { index ->
                    val api = target.availableApiLevels.getOrNull(index)
                    if (api != null) {
                        target.useApiLevel = api
                        target.scope.useApiLevel = api
                        persist()
                    }
                },
                onDismiss = { apiTarget = null }
            )
        }
    }
}

@Composable
private fun ScopeModuleCard(
    row: ScopeRow,
    onToggle: (Boolean) -> Unit,
    onPickApi: () -> Unit,
    onOpenModule: () -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth(), onClick = onOpenModule) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val icon = row.icon
            if (icon != null) {
                androidx.compose.foundation.Image(
                    bitmap = icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {}
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.app.name ?: row.app.packageName,
                    style = MiuixTheme.textStyles.subtitle,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val infoText = row.moduleInfo.buildModuleInfoText(context, row.app.versionName)
                if (infoText.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = infoText,
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (row.availableApiLevels.size > 1) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = context.getString(R.string.module_scope_selected_api_format, row.useApiLevel),
                        style = MiuixTheme.textStyles.footnote2,
                        color = accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onPickApi)
                            .padding(vertical = 2.dp, horizontal = 4.dp)
                    )
                }
                val desc = row.moduleInfo.desc
                if (!desc.isNullOrEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = desc,
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = row.enabled, onCheckedChange = onToggle)
        }
    }
}

private fun resolveUseApiLevel(savedApiLevel: Int, availableApiLevels: List<Int>, defaultApiLevel: Int): Int {
    if (availableApiLevels.isEmpty()) {
        return if (savedApiLevel > 0) savedApiLevel else defaultApiLevel
    }
    if (availableApiLevels.contains(savedApiLevel)) return savedApiLevel
    if (availableApiLevels.contains(defaultApiLevel)) return defaultApiLevel
    return availableApiLevels[availableApiLevels.size - 1]
}

/** 打开模块的设置页；没有声明设置 Activity 时回退到模块主页面。 */
fun launchSpecificActivityOrMain(context: Context, packageName: String) {
    try {
        val pm = context.packageManager
        val specificIntent = Intent(Intent.ACTION_MAIN)
        specificIntent.addCategory("de.robv.android.xposed.category.MODULE_SETTINGS")
        specificIntent.setPackage(packageName)
        val resolveInfo = pm.resolveActivity(specificIntent, PackageManager.MATCH_DEFAULT_ONLY)
        if (resolveInfo != null) {
            context.startActivity(specificIntent)
        } else {
            val launchIntent = pm.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) context.startActivity(launchIntent)
        }
    } catch (t: Throwable) {
        Log.e("ModuleScopeScreen", "Failed to launch module activity", t)
    }
}

/** 模块作用域页宿主 Activity。 */
class ModuleScopeActivity : FpaActivity() {
    companion object {
        private const val EXTRA_TARGET_APP = "target_app"

        @JvmStatic
        fun createIntent(context: Context, targetApp: String): Intent {
            val intent = Intent(context, ModuleScopeActivity::class.java)
            intent.putExtra(EXTRA_TARGET_APP, targetApp)
            return intent
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val targetApp = intent.getStringExtra(EXTRA_TARGET_APP)
        if (targetApp.isNullOrEmpty()) {
            finish()
            return
        }
        setContent {
            FpaPageTheme {
                ModuleScopeScreen(targetApp = targetApp, onBack = { finish() })
            }
        }
    }
}
