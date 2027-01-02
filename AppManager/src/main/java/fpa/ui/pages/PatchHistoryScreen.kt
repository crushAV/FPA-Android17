package fpa.ui.pages

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import `fun`.fpa.FPAApp
import `fun`.fpa.R
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.utils.LastPatchExport
import `fun`.fpa.utils.LastPatchInfo
import `fun`.fpa.utils.PMUtils
import `fun`.fpa.utils.PatchHistoryRecord
import `fun`.fpa.utils.PatchHistoryStore
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream

private fun formatHistoryTime(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

private fun formatHistorySize(context: Context, bytes: Long): String =
    android.text.format.Formatter.formatShortFileSize(context, bytes)

private fun engineLabel(context: Context, engine: Int): String = when (engine) {
    PatchConfig.BYPASS_ENGINE_NPATCH -> context.getString(R.string.patch_bypass_engine_npatch)
    PatchConfig.BYPASS_ENGINE_XPATCH -> context.getString(R.string.patch_bypass_engine_xpatch)
    PatchConfig.BYPASS_ENGINE_GOTBINDER -> context.getString(R.string.patch_bypass_engine_gotbinder)
    else -> context.getString(R.string.patch_bypass_engine_fpa)
}

/**
 * 补丁历史页：
 * 列出每次成功修补生成的产物副本，支持重新安装、分享、导出、删除与清空全部历史记录。
 * 参考 XPatch PatchHistoryScreen 的交互结构，用 FPA 的 Miuix 组件与二级页脚手架实现。
 */
@Composable
fun PatchHistoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val spacing = LocalUiSpacing.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf<List<PatchHistoryRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var deleteTarget by remember { mutableStateOf<PatchHistoryRecord?>(null) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(reloadKey) {
        loading = true
        records = withContext(Dispatchers.IO) { PatchHistoryStore.list(context.applicationContext) }
        loading = false
    }

    fun toast(text: String) {
        FPAApp.toast(text)
    }

    fun reload() {
        reloadKey += 1
    }

    fun installRecord(record: PatchHistoryRecord) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val payload = PatchHistoryStore.payloadFile(context, record)
                if (!payload.isFile || payload.length() <= 0L) {
                    toast(context.getString(R.string.patch_history_missing))
                    reload()
                    return@launch
                }
                toast(context.getString(R.string.patch_history_install_preparing))
                val staged = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "history_install_${record.id}").apply {
                        deleteRecursively()
                        mkdirs()
                    }
                    if (!record.split) {
                        val apk = File(dir, "base.apk")
                        payload.copyTo(apk, overwrite = true)
                        Pair(apk, emptyList<File>())
                    } else {
                        extractSplitArchive(payload, dir)
                    }
                }
                val base = staged.first
                if (record.split) {
                    PMUtils.installApks(context, base.absolutePath, staged.second.map { it.absolutePath })
                } else {
                    PMUtils.installApk(context, base.absolutePath)
                }
            } catch (t: Throwable) {
                toast(context.getString(R.string.patch_history_action_failed, t.message ?: t.toString()))
            } finally {
                busy = false
            }
        }
    }

    fun shareRecord(record: PatchHistoryRecord) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val payload = PatchHistoryStore.payloadFile(context, record)
                if (!payload.isFile || payload.length() <= 0L) {
                    toast(context.getString(R.string.patch_history_missing))
                    reload()
                    return@launch
                }
                val shared = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "history_share").apply { mkdirs() }
                    val file = File(dir, record.fileName)
                    payload.copyTo(file, overwrite = true)
                    file
                }
                val uri = FileProvider.getUriForFile(
                    context, context.packageName + ".FileProvider", shared
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = record.mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, record.appName))
            } catch (t: Throwable) {
                toast(context.getString(R.string.patch_history_action_failed, t.message ?: t.toString()))
            } finally {
                busy = false
            }
        }
    }

    fun exportRecord(record: PatchHistoryRecord) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val payload = PatchHistoryStore.payloadFile(context, record)
                if (!payload.isFile || payload.length() <= 0L) {
                    toast(context.getString(R.string.patch_history_missing))
                    reload()
                    return@launch
                }
                val info = LastPatchInfo(
                    packageName = record.packageName,
                    appName = record.appName,
                    savedAt = record.savedAt,
                    fileName = record.fileName,
                    payloadName = record.payloadName,
                    mimeType = record.mimeType,
                    sizeBytes = record.sizeBytes,
                    split = record.split
                )
                val result = withContext(Dispatchers.IO) {
                    LastPatchExport.exportPayloadToConfigured(context.applicationContext, payload, info)
                }
                toast(context.getString(R.string.patch_history_exported_format, result.path))
            } catch (t: Throwable) {
                toast(context.getString(R.string.patch_history_action_failed, t.message ?: t.toString()))
            } finally {
                busy = false
            }
        }
    }

    FpaPage(
        title = stringResource(R.string.patch_history_title),
        subtitle = stringResource(
            R.string.patch_history_subtitle_format,
            records.size,
            formatHistorySize(context, records.sumOf { it.sizeBytes })
        ),
        onBack = onBack,
        actions = {
            TextButton(
                text = stringResource(R.string.patch_history_clear_all),
                onClick = { showClearAllConfirm = true }
            )
        }
    ) {
        if (records.isEmpty() && !loading) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = stringResource(R.string.patch_history_empty),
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
                    bottom = 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.listGap)
            ) {
                items(items = records, key = { it.id }) { record ->
                    PatchHistoryCard(
                        record = record,
                        payloadExists = PatchHistoryStore.payloadExists(context, record),
                        busy = busy,
                        accent = accent,
                        onInstall = { installRecord(record) },
                        onShare = { shareRecord(record) },
                        onExport = { exportRecord(record) },
                        onDelete = { deleteTarget = record }
                    )
                }
            }
        }
    }

    val target = deleteTarget
    if (target != null) {
        FpaMessageDialog(
            title = stringResource(R.string.patch_history_delete_confirm_title),
            message = stringResource(R.string.patch_history_delete_confirm_message),
            confirmText = stringResource(R.string.patch_history_delete),
            dismissText = stringResource(android.R.string.cancel),
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        PatchHistoryStore.delete(context.applicationContext, target.id)
                    }
                    reload()
                }
            },
            onDismiss = { deleteTarget = null }
        )
    }

    if (showClearAllConfirm) {
        FpaMessageDialog(
            title = stringResource(R.string.patch_history_clear_all_confirm_title),
            message = stringResource(R.string.patch_history_clear_all_confirm_message),
            confirmText = stringResource(R.string.patch_history_clear_all_confirm),
            dismissText = stringResource(android.R.string.cancel),
            onConfirm = {
                showClearAllConfirm = false
                scope.launch {
                    val cleared = withContext(Dispatchers.IO) {
                        PatchHistoryStore.clearAll(context.applicationContext)
                    }
                    toast(
                        context.getString(
                            if (cleared) R.string.patch_history_cleared_all
                            else R.string.patch_history_clear_failed
                        )
                    )
                    reload()
                }
            },
            onDismiss = { showClearAllConfirm = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PatchHistoryCard(
    record: PatchHistoryRecord,
    payloadExists: Boolean,
    busy: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    onInstall: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val version = buildString {
        if (record.versionName.isNotBlank()) append(record.versionName)
        if (record.versionCode > 0L) {
            if (isNotEmpty()) append(" (")
            append(record.versionCode)
            if (contains('(')) append(")")
        }
    }
    val mode = when {
        record.standalone -> stringResource(R.string.patch_history_standalone)
        record.dynamicMode -> stringResource(R.string.patch_history_dynamic)
        else -> stringResource(R.string.patch_history_normal)
    }
    val meta = buildString {
        append(engineLabel(context, record.engine))
        if (record.bypassAlias.isNotBlank()) append(" · ").append(record.bypassAlias)
        append(" · ").append(mode)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = record.appName.ifBlank { record.packageName },
                    style = MiuixTheme.textStyles.title4,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (!payloadExists) {
                    Text(
                        text = stringResource(R.string.patch_history_missing),
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.error
                    )
                }
            }
            if (version.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = version,
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.onSurfaceVariantSummary
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = record.packageName,
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "${formatHistoryTime(record.savedAt)} · ${formatHistorySize(context, record.sizeBytes)}",
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            Text(
                text = meta,
                style = MiuixTheme.textStyles.footnote2,
                color = accent
            )
            if (payloadExists) {
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        text = stringResource(R.string.patch_history_install),
                        onClick = onInstall,
                        enabled = !busy
                    )
                    TextButton(
                        text = stringResource(R.string.patch_history_share),
                        onClick = onShare,
                        enabled = !busy
                    )
                    TextButton(
                        text = stringResource(R.string.patch_history_export),
                        onClick = onExport,
                        enabled = !busy
                    )
                    TextButton(
                        text = stringResource(R.string.patch_history_delete),
                        onClick = onDelete,
                        enabled = !busy
                    )
                }
            } else {
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        text = stringResource(R.string.patch_history_delete),
                        onClick = onDelete,
                        enabled = !busy
                    )
                }
            }
        }
    }
}

/** 拆分历史 .apks：解压 base.apk 与 split apk，返回 base + splits；阻止 Zip Slip。 */
private fun extractSplitArchive(archive: File, dir: File): Pair<File, List<File>> {
    var base: File? = null
    val splits = ArrayList<File>()
    ZipInputStream(FileInputStream(archive)).use { zis ->
        while (true) {
            val entry = zis.nextEntry ?: break
            if (entry.isDirectory) continue
            val name = File(entry.name).name
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val out = File(dir, name)
            FileOutputStream(out).use { os -> zis.copyTo(os) }
            if (name == "base.apk") base = out else splits.add(out)
        }
    }
    val baseFile = base ?: throw IllegalStateException("base.apk missing in split archive")
    return baseFile to splits
}
