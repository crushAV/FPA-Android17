package fpa.ui.pages

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import java.io.IOException
import java.security.MessageDigest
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
    var actionTarget by remember { mutableStateOf<RepoDownloadTarget?>(null) }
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
                                onPickAsset = { asset ->
                                    actionTarget = RepoDownloadTarget(group.tag, asset.fileName, asset.sha256)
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
                    val url = try {
                        buildRepoFileUrl(info.pkg, target.tag, target.fileName)
                    } catch (t: Throwable) {
                        noticeMessage = t.message ?: t.toString()
                        null
                    }
                    if (url != null) {
                        if (which == 0) {
                            val cachePath = File(
                                context.cacheDir,
                                RandomUtils.getRandomString(8) + ".apk"
                            ).absolutePath
                            downloadAndInstall(context, info.pkg, url, cachePath, target.sha256) { message ->
                                noticeMessage = message ?: "Install result is null"
                            }
                        } else {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            } catch (t: Throwable) {
                                noticeMessage = context.getString(R.string.common_open_failed)
                            }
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
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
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
private fun RepoVersionCard(group: RepoVersionGroup, accent: androidx.compose.ui.graphics.Color, onPickAsset: (RepoAssetRow) -> Unit) {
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
                        .clickable { onPickAsset(asset) }
                        .padding(vertical = 6.dp)
                )
            }
        }
    }
}

private data class RepoAssetRow(val fileName: String, val apiSuffix: String, val sha256: String = "")

private data class RepoDownloadTarget(val tag: String, val fileName: String, val sha256: String)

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
            val rawSha = obj.optString("sha256", obj.optString("file_sha256", "")).trim().lowercase()
            val sha256 = if (`fun`.fpa.repo.RepoIntegrityPolicy.isValidSha256(rawSha)) rawSha else ""
            assets.add(RepoAssetRow(fileName, if (apiLabel == null) "" else " (Api $apiLabel)", sha256))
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

private const val MAX_REPO_APK_BYTES = 512L * 1024 * 1024
private const val REPO_SIGNER_PREFS = "fpa_repo_signers"

/** 固定仓库域名，拒绝路径分隔符/控制字符，避免从索引注入任意 URL。 */
private fun buildRepoFileUrl(pkg: String, tag: String, fileName: String): String =
    `fun`.fpa.repo.RepoIntegrityPolicy.buildFileUrl(REPO_FILE_BASE, pkg, tag, fileName)

private fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { String.format(Locale.US, "%02x", it) }
}

private fun fileSha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
}

/**
 * 客户端 best-effort 完整性校验：
 * 1. 文件大小上限与可选的 SHA-256（服务端提供时）；
 * 2. APK 包名必须与仓库模块 id 一致且必须已签名；
 * 3. 同一模块的签名证书首次记录后固定（TOFU），后续变更直接拒绝。
 * 返回本次签名证书指纹（逗号分隔），安装成功后写入固定记录。
 */
private fun verifyRepoApk(context: Context, expectedPkg: String, apkPath: String, expectedSha256: String): String {
    val file = File(apkPath)
    if (!file.isFile || file.length() <= 0) throw IOException("Downloaded APK is empty")
    if (file.length() > MAX_REPO_APK_BYTES) throw IOException("Downloaded APK is too large")
    if (expectedSha256.isNotEmpty()) {
        val actual = fileSha256Hex(file)
        if (!actual.equals(expectedSha256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch")
        }
    }
    val pm = context.packageManager
    val archive = pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
        ?: throw IOException("Unable to parse downloaded APK")
    if (archive.packageName != expectedPkg) {
        throw IOException("APK package mismatch: " + archive.packageName)
    }
    val signingInfo = archive.signingInfo
    val currentSigners = signingInfo?.apkContentsSigners
    val historySigners = signingInfo?.signingCertificateHistory
    @Suppress("DEPRECATION")
    val legacySigners = archive.signatures
    val signerBytes: List<ByteArray> = when {
        !currentSigners.isNullOrEmpty() -> currentSigners.map { it.toByteArray() }
        !historySigners.isNullOrEmpty() -> historySigners.map { it.toByteArray() }
        !legacySigners.isNullOrEmpty() -> legacySigners.map { it.toByteArray() }
        else -> throw IOException("Downloaded APK is unsigned")
    }
    val fingerprint = signerBytes.map { sha256Hex(it) }.sorted().joinToString(",")
    val prefs = context.getSharedPreferences(REPO_SIGNER_PREFS, Context.MODE_PRIVATE)
    val recorded = prefs.getString(expectedPkg, null)
    if (recorded != null && recorded != fingerprint) {
        throw IOException("APK signing certificate changed for " + expectedPkg)
    }
    return fingerprint
}

private fun rememberRepoSigner(context: Context, pkg: String, fingerprint: String) {
    val prefs = context.getSharedPreferences(REPO_SIGNER_PREFS, Context.MODE_PRIVATE)
    if (prefs.getString(pkg, null) == null) {
        prefs.edit().putString(pkg, fingerprint).apply()
    }
}

private fun downloadAndInstall(
    context: Context,
    expectedPkg: String,
    url: String,
    cachePath: String,
    expectedSha256: String,
    onError: (String?) -> Unit
) {
    Async.runLoading(context) { operator ->
        try {
            operator.setText(context.getString(R.string.repo_downloading))
            HttpUtils.download(url, cachePath)
            operator.setText(context.getString(R.string.repo_preparing_install))
            val signerFingerprint = verifyRepoApk(context, expectedPkg, cachePath, expectedSha256)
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
                        rememberRepoSigner(context, expectedPkg, signerFingerprint)
                        FPAApp.toast(context.getString(R.string.repo_install_complete))
                    }
                } finally {
                    stage.cleanup()
                }
            } else {
                rememberRepoSigner(context, expectedPkg, signerFingerprint)
                Async.runOnUi { PMUtils.installApk(context, cachePath) }
            }
        } catch (t: Throwable) {
            File(cachePath).delete()
            val msg = t.message ?: t.toString()
            Async.runOnUi { onError(msg) }
        }
    }
}
