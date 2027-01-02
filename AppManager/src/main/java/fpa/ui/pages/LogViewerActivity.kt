package fpa.ui.pages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import kotlinx.coroutines.flow.collect
import `fun`.fpa.R
import `fun`.fpa.log.LogModels
import `fun`.fpa.log.LogRepository
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.io.FileOutputStream

private const val LOG_PAGE_SIZE = 80

private class LogRow(val entry: LogModels.LogEntryItem) {
    var expanded by mutableStateOf(false)
}

/** 日志查看页的状态与后台读写逻辑。 */
private class LogViewerState(
    private val context: Context,
    val targetPackageName: String,
    val targetLabel: String
) {
    val entries = mutableStateListOf<LogRow>()
    var sources by mutableStateOf<List<LogModels.LogSourceItem>>(emptyList())
        private set
    var currentSource by mutableStateOf<LogModels.LogSourceItem?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var loadingOlder by mutableStateOf(false)
        private set
    var pendingScrollToBottom by mutableStateOf(false)
    var showSourcePicker by mutableStateOf(false)
    var showClearConfirm by mutableStateOf(false)
    var showAllFilesPrompt by mutableStateOf(false)

    private var reader: LogRepository.PagedLogReader? = null
    private var reachedStart = true
    private var generation = 0
    private val main = Handler(Looper.getMainLooper())

    private fun toast(resId: Int) {
        Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()
    }

    private fun currentSourceId(): String =
        currentSource?.id ?: LogRepository.FRAMEWORK_SOURCE_ID

    fun loadSources() {
        loading = true
        val gen = ++generation
        Thread({
            val loaded = LogRepository.loadSources(context, targetPackageName)
            main.post {
                if (gen != generation) return@post
                sources = loaded
                var defaultSource = loaded.firstOrNull { it.id == LogRepository.FRAMEWORK_SOURCE_ID }
                if (defaultSource == null && loaded.isNotEmpty()) defaultSource = loaded[0]
                switchSource(defaultSource)
            }
        }, "log-viewer-sources").start()
    }

    fun switchSource(source: LogModels.LogSourceItem?) {
        currentSource = source
        val newReader = if (source == null) null else LogRepository.openReader(targetPackageName, source.id)
        reader = newReader
        val gen = ++generation
        entries.clear()
        loading = true
        loadingOlder = false
        reachedStart = false
        Thread({
            val page = if (newReader != null) newReader.loadPreviousPage(LOG_PAGE_SIZE) else emptyList()
            main.post {
                if (gen != generation) return@post
                entries.clear()
                for (item in page) entries.add(LogRow(item))
                reachedStart = newReader == null || !newReader.hasMore()
                loading = false
                pendingScrollToBottom = page.isNotEmpty()
            }
        }, "log-viewer-initial").start()
    }

    fun loadOlder() {
        val current = reader ?: return
        if (loading || loadingOlder || reachedStart || !current.hasMore()) return
        loadingOlder = true
        val gen = generation
        Thread({
            val page = current.loadPreviousPage(LOG_PAGE_SIZE)
            main.post {
                if (gen != generation) {
                    loadingOlder = false
                    return@post
                }
                if (page.isNotEmpty()) {
                    val rows = page.map { LogRow(it) }
                    entries.addAll(0, rows)
                } else {
                    reachedStart = true
                }
                reachedStart = reachedStart || !current.hasMore()
                loadingOlder = false
            }
        }, "log-viewer-more").start()
    }

    fun copyAll() {
        val sourceId = currentSourceId()
        Thread({
            val text = LogRepository.readAllText(targetPackageName, sourceId)
            main.post {
                if (text.isEmpty()) {
                    toast(R.string.log_viewer_empty_logs)
                    return@post
                }
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                if (clipboard == null) {
                    toast(R.string.log_viewer_copy_failed)
                    return@post
                }
                clipboard.setPrimaryClip(ClipData.newPlainText("FPA log", text))
                toast(R.string.log_viewer_copied_format)
            }
        }).start()
    }

    fun shareAll() {
        val sourceId = currentSourceId()
        Thread({
            val text = LogRepository.readAllText(targetPackageName, sourceId)
            if (text.isEmpty()) {
                main.post { toast(R.string.log_viewer_empty_logs) }
                return@Thread
            }
            val out = try {
                File(context.cacheDir, "fpa-log-" + System.currentTimeMillis() + ".txt").also { file ->
                    FileOutputStream(file).use { fos -> fos.write(text.toByteArray(Charsets.UTF_8)) }
                }
            } catch (t: Throwable) {
                main.post { toast(R.string.log_viewer_copy_failed) }
                return@Thread
            }
            main.post {
                try {
                    val uri: Uri = FileProvider.getUriForFile(
                        context,
                        context.packageName + ".FileProvider",
                        out
                    )
                    val intent = Intent(Intent.ACTION_SEND)
                    intent.type = "text/plain"
                    intent.putExtra(Intent.EXTRA_STREAM, uri)
                    intent.putExtra(Intent.EXTRA_SUBJECT, targetLabel + " FPA log")
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(
                        Intent.createChooser(intent, context.getString(R.string.log_viewer_share_all))
                    )
                } catch (t: Throwable) {
                    toast(R.string.log_viewer_copy_failed)
                }
            }
        }).start()
    }

    fun requestClear() {
        if (!Environment.isExternalStorageManager()) {
            showAllFilesPrompt = true
            return
        }
        showClearConfirm = true
    }

    fun clearLogs() {
        val sourceId = currentSourceId()
        val source = currentSource
        loading = true
        Thread({
            val cleared = LogRepository.clearLogs(targetPackageName, sourceId)
            main.post {
                if (!cleared) {
                    loading = false
                    toast(R.string.log_viewer_clear_failed)
                    return@post
                }
                toast(R.string.log_viewer_cleared)
                switchSource(source)
            }
        }, "log-viewer-clear").start()
    }

    fun openAllFilesSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
        intent.data = Uri.parse("package:" + context.packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallback)
        }
    }
}

@Composable
private fun LogViewerScreen(state: LogViewerState, onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val spacing = LocalUiSpacing.current
    val listState = rememberLazyListState()

    LaunchedEffect(state.pendingScrollToBottom, state.loading) {
        if (state.pendingScrollToBottom && !state.loading) {
            state.pendingScrollToBottom = false
            if (state.entries.isNotEmpty()) {
                listState.scrollToItem(state.entries.lastIndex)
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { index ->
            if (index <= 3) state.loadOlder()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FpaPage(
            title = context.getString(R.string.log_viewer_title),
            subtitle = state.targetLabel,
            onBack = onBack
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.horizontal),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(text = context.getString(R.string.log_viewer_copy_all), onClick = { state.copyAll() })
                TextButton(text = context.getString(R.string.log_viewer_export_share), onClick = { state.shareAll() })
                TextButton(text = context.getString(R.string.log_viewer_clear), onClick = { state.requestClear() })
            }
            val sourceLabel = state.currentSource?.displayName
                ?: context.getString(R.string.log_viewer_framework_label)
            Text(
                text = context.getString(R.string.log_viewer_current_source_format, sourceLabel),
                style = MiuixTheme.textStyles.footnote1,
                color = accent,
                modifier = Modifier
                    .padding(horizontal = spacing.horizontal, vertical = 4.dp)
                    .clickable {
                        if (state.sources.isNotEmpty()) state.showSourcePicker = true
                    }
            )
            if (state.loadingOlder || state.loading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.horizontal, vertical = 4.dp)
                )
            }
            val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            if (!state.loading && state.entries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomInset + 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = context.getString(R.string.log_viewer_empty),
                        style = MiuixTheme.textStyles.body2,
                        color = colors.onSurfaceVariantSummary
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = spacing.horizontal,
                        end = spacing.horizontal,
                        top = 6.dp,
                        bottom = bottomInset + 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.listGap)
                ) {
                    items(items = state.entries, key = { it.entry.stableId }) { row ->
                        LogEntryCard(row = row)
                    }
                }
            }
        }

        if (state.showSourcePicker) {
            FpaActionListDialog(
                title = context.getString(R.string.log_viewer_select_source_title),
                options = state.sources.map { it.displayName },
                onSelect = { index ->
                    val source = state.sources.getOrNull(index)
                    if (source != null) state.switchSource(source)
                },
                onDismiss = { state.showSourcePicker = false }
            )
        }

        if (state.showClearConfirm) {
            val sourceName = state.currentSource?.displayName
                ?: context.getString(R.string.log_viewer_framework_label)
            FpaMessageDialog(
                title = context.getString(R.string.log_viewer_clear_confirm_title),
                message = context.getString(R.string.log_viewer_clear_confirm_message, sourceName),
                confirmText = context.getString(R.string.log_viewer_clear),
                dismissText = context.getString(R.string.dialog_cancel),
                onConfirm = {
                    state.showClearConfirm = false
                    state.clearLogs()
                },
                onDismiss = { state.showClearConfirm = false }
            )
        }

        if (state.showAllFilesPrompt) {
            FpaMessageDialog(
                title = context.getString(R.string.dialog_hint_title),
                message = context.getString(R.string.main_all_files_access_message),
                confirmText = context.getString(R.string.main_open_settings),
                dismissText = context.getString(R.string.dialog_cancel),
                onConfirm = {
                    state.showAllFilesPrompt = false
                    state.openAllFilesSettings()
                },
                onDismiss = { state.showAllFilesPrompt = false }
            )
        }
    }
}

@Composable
private fun LogEntryCard(row: LogRow) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth(), onClick = { row.expanded = !row.expanded }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = row.entry.timestamp,
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = row.entry.content ?: "",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurface,
                maxLines = if (row.expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = context.getString(
                    if (row.expanded) R.string.log_viewer_collapse else R.string.log_viewer_expand
                ),
                style = MiuixTheme.textStyles.footnote2,
                color = accent
            )
        }
    }
}

/** 日志查看页宿主 Activity（原来的 LogViewerActivity + LogViewerAdapter）。 */
class LogViewerActivity : FpaActivity() {

    companion object {
        private const val EXTRA_TARGET_PACKAGE = "target_package"
        private const val EXTRA_TARGET_LABEL = "target_label"

        @JvmStatic
        fun createIntent(context: Context, targetPackageName: String, targetLabel: String): Intent {
            val intent = Intent(context, LogViewerActivity::class.java)
            intent.putExtra(EXTRA_TARGET_PACKAGE, targetPackageName)
            intent.putExtra(EXTRA_TARGET_LABEL, targetLabel)
            return intent
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val targetPackageName = intent.getStringExtra(EXTRA_TARGET_PACKAGE)
        var targetLabel = intent.getStringExtra(EXTRA_TARGET_LABEL)
        if (targetPackageName.isNullOrEmpty()) {
            finish()
            return
        }
        if (targetLabel.isNullOrEmpty()) targetLabel = targetPackageName
        val state = LogViewerState(this, targetPackageName, targetLabel)
        state.loadSources()
        setContent {
            FpaPageTheme {
                LogViewerScreen(state = state, onBack = { finish() })
            }
        }
    }
}
