package fpa.ui.pages

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.text.TextUtils
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fpa.ui.components.SegmentedControl
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.FPAApp
import `fun`.fpa.RemoteInstallResult
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.repo.RepoData
import `fun`.fpa.scope.DaemonServiceController
import `fun`.fpa.utils.HttpUtils
import `fun`.fpa.utils.PMUtils
import `fun`.fpa.utils.RandomUtils
import `fun`.fpa.utils.async.Async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.noties.markwon.Markwon
import io.noties.markwon.SoftBreakAddsNewLinePlugin
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tasklist.TaskListPlugin
import io.noties.markwon.html.HtmlPlugin
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.res.stringResource
import `fun`.fpa.R

private val detailTimeFormat: ThreadLocal<SimpleDateFormat> = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
}

private fun formatDetailTime(ms: Long): String {
    return detailTimeFormat.get()!!.format(Date(ms))
}

private const val REPO_FILE_BASE = "https://repo.fpfast.top/repo/file/"
private const val REPO_INFO_BASE = "https://repo.fpfast.top/repo/info/"

/** 仓库详情页（原来的 RepoItemAct）：模块信息（WebView）与模块下载两个页签。 */
@Composable
fun RepoDetailScreen(pkg: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val info = remember(pkg) { RepoItemAct.sModuleCache[pkg] }
    if (info == null) {
        LaunchedEffect(pkg) { onBack() }
        return
    }

    val moduleName = if (info.desc.isNullOrEmpty()) info.pkg else info.desc
    var tab by remember { mutableStateOf(0) }
    var readmeReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // WebView 首次初始化开销较大，避开 Activity 打开转场的前几帧。
        delay(280)
        readmeReady = true
    }
    var groups by remember { mutableStateOf<List<RepoVersionGroup>>(emptyList()) }
    var loadingVersions by remember { mutableStateOf(false) }
    var versionsLoaded by remember { mutableStateOf(false) }
    var versionsError by remember { mutableStateOf<String?>(null) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }
    var actionTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    val uiScope = rememberCoroutineScope()

    suspend fun loadVersions() {
        if (loadingVersions) return
        loadingVersions = true
        versionsError = null
        try {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val text = HttpUtils.getString(REPO_INFO_BASE + info.pkg)
                    parseRepoGroups(text, info) to null
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    emptyList<RepoVersionGroup>() to (t.message ?: t.toString())
                }
            }
            groups = loaded.first
            versionsError = loaded.second
            versionsLoaded = true
        } finally {
            loadingVersions = false
        }
    }

    LaunchedEffect(tab) {
        if (tab == 1 && !versionsLoaded) loadVersions()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FpaPage(
            title = stringResource(R.string.repo_detail_title_format, moduleName),
            subtitle = info.pkg,
            onBack = onBack
        ) {
            SegmentedControl(
                options = listOf(
                stringResource(R.string.repo_tab_info),
                stringResource(R.string.repo_tab_download)
            ),
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.padding(horizontal = spacing.horizontal, vertical = 4.dp)
            )

            if (tab == 0) {
                RepoReadme(info = info, ready = readmeReady)
            } else {
                if (loadingVersions) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.horizontal, vertical = 6.dp)
                    )
                }
                val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                if (groups.isEmpty() && !loadingVersions) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = bottomInset + 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = if (versionsError != null) stringResource(R.string.repo_versions_load_failed_format, versionsError ?: "") else stringResource(R.string.repo_versions_empty),
                            style = MiuixTheme.textStyles.body2,
                            color = colors.onSurfaceVariantSummary
                        )
                        if (versionsError != null) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(
                                text = stringResource(R.string.common_refresh),
                                onClick = { uiScope.launch { loadVersions() } }
                            )
                        }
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
                        val err = versionsError
                        if (err != null) {
                            item(key = "versions_error") {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = stringResource(R.string.repo_versions_load_failed_format, err),
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = colors.onSurfaceVariantSummary
                                    )
                                    TextButton(
                                        text = stringResource(R.string.common_refresh),
                                        onClick = { uiScope.launch { loadVersions() } }
                                    )
                                }
                            }
                        }
                        items(items = groups, key = { it.tag }) { group ->
                            RepoVersionCard(
                                group = group,
                                accent = LocalAccentColor.current,
                                onPickAsset = { fileName ->
                                    actionTarget = group.tag to fileName
                                }
                            )
                        }
                    }
                }
            }
        }

        val target = actionTarget
        if (target != null) {
            FpaActionListDialog(
                title = stringResource(R.string.repo_action_picker_title),
                options = listOf(
                stringResource(R.string.repo_action_download_install),
                stringResource(R.string.repo_action_browser_download)
            ),
                onSelect = { which ->
                    val url = REPO_FILE_BASE + info.pkg + "/" + target.first + "/" + target.second
                    if (which == 0) {
                        val cachePath = File(
                            context.cacheDir,
                            RandomUtils.getRandomString(8) + ".apk"
                        ).absolutePath
                        downloadAndInstall(context, url, cachePath) { message ->
                            noticeMessage = message ?: "Install result is null"
                        }
                    } else {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        } catch (t: Throwable) {
                            noticeMessage = context.getString(R.string.common_open_failed)
                        }
                    }
                },
                onDismiss = { actionTarget = null }
            )
        }

        val message = noticeMessage
        if (message != null && actionTarget == null) {
            FpaMessageDialog(
                title = stringResource(R.string.dialog_hint_title),
                message = message,
                onConfirm = { noticeMessage = null },
                onDismiss = { noticeMessage = null }
            )
        }
    }
}

@Composable
private fun RepoReadme(info: RepoData.ModuleInfo, ready: Boolean) {
    if (!ready) {
        Box(modifier = Modifier.fillMaxSize())
    } else {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.javaScriptEnabled = false
                    loadDataWithBaseURL(null, info.readme_html ?: "", "text/html", "utf-8", null)
                }
            },
            onRelease = { webView ->
                webView.stopLoading()
                webView.destroy()
            }
        )
    }
}

private val repoMarkwonLock = Any()

@Volatile
private var repoMarkwon: Markwon? = null

/** Markwon 构建开销较高，所有版本卡片复用同一实例。 */
private fun getRepoMarkwon(ctx: Context): Markwon {
    repoMarkwon?.let { return it }
    synchronized(repoMarkwonLock) {
        repoMarkwon?.let { return it }
        val built = Markwon.builder(ctx.applicationContext)
            .usePlugin(SoftBreakAddsNewLinePlugin.create())
            .usePlugin(HtmlPlugin.create())
            .usePlugin(TablePlugin.create(ctx.applicationContext))
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(TaskListPlugin.create(ctx.applicationContext))
            .build()
        repoMarkwon = built
        return built
    }
}

@Composable
private fun RepoVersionCard(group: RepoVersionGroup, accent: androidx.compose.ui.graphics.Color, onPickAsset: (String) -> Unit) {
    val colors = MiuixTheme.colorScheme
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                text = group.title,
                style = MiuixTheme.textStyles.subtitle,
                color = colors.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.repo_updated_at_format, formatDetailTime(group.versionTime)),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            if (group.descText.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                AndroidView(
                    modifier = Modifier.fillMaxWidth(),
                    factory = { ctx ->
                        TextView(ctx).apply {
                            textSize = 13f
                            setTextColor(colors.onSurface.toArgb())
                            getRepoMarkwon(ctx).setMarkdown(this, group.descText)
                        }
                    }
                )
            }
            group.assets.forEach { asset ->
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.repo_file_label_format, asset.fileName, asset.apiSuffix),
                    style = MiuixTheme.textStyles.footnote1,
                    color = accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPickAsset(asset.fileName) }
                        .padding(vertical = 6.dp)
                )
            }
        }
    }
}

private data class RepoAssetRow(val fileName: String, val apiSuffix: String)

private data class RepoVersionGroup(
    val tag: String,
    val title: String,
    val versionTime: Long,
    val descText: String,
    val assets: List<RepoAssetRow>
)

private fun parseRepoGroups(jsonText: String, info: RepoData.ModuleInfo): List<RepoVersionGroup> {
    val groups = ArrayList<RepoVersionGroup>()
    val root = JSONObject(jsonText)
    val versions = root.optJSONArray("modules") ?: return groups
    val map = LinkedHashMap<String, MutableList<JSONObject>>()
    for (i in 0 until versions.length()) {
        val ver = versions.optJSONObject(i) ?: continue
        val tag = ver.optString("tag")
        map.getOrPut(tag) { ArrayList() }.add(ver)
    }
    for ((tag, list) in map) {
        if (list.isEmpty()) continue
        val first = list[0]
        val title = "${first.optString("updateInfo")} (${first.optString("version")})"
        val time = first.optLong("version_time")
        val desc = first.optString("desc_text")
        val assets = ArrayList<RepoAssetRow>()
        for (obj in list) {
            val fileName = obj.optString("file_name")
            val apiLabel = buildApiLabel(
                obj.optInt("xplspmax", first.optInt("xplspmax", info.xplspmax)),
                obj.optInt("xplegacymax", first.optInt("xplegacymax", info.xplegacymax))
            )
            assets.add(RepoAssetRow(fileName, if (apiLabel == null) "" else " (Api $apiLabel)"))
        }
        groups.add(RepoVersionGroup(tag, title, time, desc, assets))
    }
    return groups
}

private fun buildApiLabel(xplspmax: Int, xplegacymax: Int): String? {
    val values = ArrayList<String>(2)
    if (xplspmax > 0) values.add(xplspmax.toString())
    if (xplegacymax > 0) values.add(xplegacymax.toString())
    if (values.isEmpty()) return null
    return values.joinToString(",")
}

private fun downloadAndInstall(context: Context, url: String, cachePath: String, onError: (String?) -> Unit) {
    Async.runLoading(context) { operator ->
        try {
            operator.setText(context.getString(R.string.repo_downloading))
            HttpUtils.download(url, cachePath)
            operator.setText(context.getString(R.string.repo_preparing_install))
            if (ShizukuHelper.hasPermission() && DaemonServiceController.isConnected()) {
                val stage = PMUtils.stageForRemoteInstall(context, java.util.Collections.singletonList(cachePath))
                try {
                    operator.setText(context.getString(R.string.repo_installing))
                    val result = DaemonServiceController.callWithReconnect<RemoteInstallResult>(10) { svc ->
                        svc.installApk(stage.stagedPaths[0])
                    }
                    if (result == null) {
                        Async.runOnUi { onError("Install result is null") }
                    } else if (!result.success) {
                        val msg = result.getDisplayMessage()
                        Async.runOnUi { onError(msg) }
                    } else {
                        FPAApp.toast(context.getString(R.string.repo_install_complete))
                    }
                } finally {
                    stage.cleanup()
                }
            } else {
                Async.runOnUi { PMUtils.installApk(context, cachePath) }
            }
        } catch (t: Throwable) {
            File(cachePath).delete()
            val msg = t.message ?: t.toString()
            Async.runOnUi { onError(msg) }
        }
    }
}
