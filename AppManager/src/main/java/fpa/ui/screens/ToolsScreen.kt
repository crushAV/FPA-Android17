package fpa.ui.screens

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import fpa.ui.anim.fpaPressFeedback
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.R
import `fun`.fpa.utils.AppLanguage
import `fun`.fpa.utils.BackupImportMode
import `fun`.fpa.utils.BackupManager
import `fun`.fpa.utils.BackupPreview
import `fun`.fpa.utils.ExportTarget
import `fun`.fpa.utils.LastPatchInfo
import `fun`.fpa.utils.LastPatchExport
import `fun`.fpa.utils.async.Async
import fpa.ui.MainActions
import fpa.ui.MainUiState
import fpa.ui.pages.FpaActionListDialog
import fpa.ui.pages.FpaMessageDialog
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ToolsScreen(state: MainUiState, actions: MainActions) {
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val accent = LocalAccentColor.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val context = LocalContext.current
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showClearDataConfirm by remember { mutableStateOf(false) }
    var showExportDirActions by remember { mutableStateOf(false) }
    val appContext = context.applicationContext
    var exportInfo by remember { mutableStateOf(LastPatchExport.read(appContext)) }
    var exportDir by remember { mutableStateOf<ExportTarget?>(LastPatchExport.savedTarget(appContext)) }
    var exportDirStoredLabel by remember { mutableStateOf(LastPatchExport.storedTargetLabel(appContext)) }
    var pendingBackupJson by remember { mutableStateOf<String?>(null) }
    var pendingBackupPreview by remember { mutableStateOf<BackupPreview?>(null) }
    var pendingBackupModeJson by remember { mutableStateOf<String?>(null) }
    // 工具页是主界面里的常驻 Tab，不会随修补页返回重建；监听 ON_RESUME 刷新导出项和导出目录。
    val lifecycleOwner = context as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        if (lifecycleOwner == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    exportInfo = LastPatchExport.read(appContext)
                    exportDir = LastPatchExport.savedTarget(appContext)
                    exportDirStoredLabel = LastPatchExport.storedTargetLabel(appContext)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }
    val languageTag = AppLanguage.read(context)
    val systemLanguageLabel = stringResource(R.string.language_system)
    val exportTimeFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    val exportDirPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val target = LastPatchExport.saveTarget(context.applicationContext, uri)
            if (target != null) {
                exportDir = target
                exportDirStoredLabel = target.label
            } else {
                Toast.makeText(
                    context,
                    context.getString(R.string.tools_export_dir_unwritable),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            Async.runLoading(appContext) { operator ->
                operator.setText(appContext.getString(R.string.tools_export_saving))
                var error: String? = null
                try {
                    val json = BackupManager.buildBackup(appContext)
                    val out = appContext.contentResolver.openOutputStream(uri, "wt")
                        ?: throw IllegalStateException("open output stream failed")
                    out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                } catch (t: Throwable) {
                    error = t.message ?: t.toString()
                }
                Handler(Looper.getMainLooper()).post {
                    val message = if (error == null) {
                        appContext.getString(R.string.tools_backup_export_success_format, uri.toString())
                    } else {
                        appContext.getString(R.string.tools_backup_export_failed_format, error ?: "unknown")
                    }
                    Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            Async.runLoading(appContext) { operator ->
                operator.setText(appContext.getString(R.string.common_processing))
                var json: String? = null
                var preview: BackupPreview? = null
                var error: String? = null
                try {
                    val input = appContext.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("open input stream failed")
                    val text = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    json = text
                    preview = BackupManager.preview(appContext, text)
                } catch (t: Throwable) {
                    error = t.message ?: t.toString()
                }
                Handler(Looper.getMainLooper()).post {
                    val loadedJson = json
                    val loadedPreview = preview
                    if (loadedJson == null || loadedPreview == null) {
                        Toast.makeText(
                            appContext,
                            appContext.getString(R.string.tools_backup_preview_failed_format, error ?: "unknown"),
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        pendingBackupJson = loadedJson
                        pendingBackupPreview = loadedPreview
                    }
                }
            }
        }
    }

    fun runBackupImport(json: String, replace: Boolean) {
        Async.runLoading(appContext) { operator ->
            operator.setText(appContext.getString(R.string.common_processing))
            var error: String? = null
            var result: `fun`.fpa.utils.BackupImportResult? = null
            try {
                result = BackupManager.importBackup(
                    appContext,
                    json,
                    if (replace) BackupImportMode.REPLACE else BackupImportMode.MERGE
                )
            } catch (t: Throwable) {
                error = t.message ?: t.toString()
            }
            Handler(Looper.getMainLooper()).post {
                val imported = result
                if (imported == null) {
                    Toast.makeText(
                        appContext,
                        appContext.getString(R.string.tools_backup_import_failed_format, error ?: "unknown"),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    val themePart = appContext.getString(
                        if (imported.themeRestored) R.string.tools_backup_theme_yes else R.string.tools_backup_theme_no
                    )
                    val message = appContext.getString(
                        R.string.tools_backup_import_success_format,
                        imported.presets.total,
                        imported.scopeTargets,
                        themePart
                    )
                    Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                    (context as? Activity)?.recreate()
                }
            }
        }
    }

    fun doExport(info: LastPatchInfo?) {
        if (info == null) {
            Toast.makeText(appContext, appContext.getString(R.string.tools_export_summary_empty), Toast.LENGTH_SHORT).show()
            return
        }
        Async.runLoading(appContext) { operator ->
            operator.setText(appContext.getString(R.string.tools_export_saving))
            var savedPath: String? = null
            var errorMessage: String? = null
            try {
                savedPath = LastPatchExport.exportToConfigured(appContext, info).path
            } catch (t: Throwable) {
                errorMessage = t.message ?: t.toString()
            }
            Handler(Looper.getMainLooper()).post {
                val finalPath = savedPath
                val finalError = errorMessage
                val message = if (finalPath != null) {
                    appContext.getString(R.string.tools_export_done_path_format, finalPath)
                } else {
                    appContext.getString(R.string.tools_export_failed_format, finalError ?: "unknown")
                }
                Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = stringResource(R.string.tab_tools),
            subtitle = stringResource(R.string.tools_subtitle),
            color = Color.Transparent,
            defaultWindowInsetsPadding = false
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = spacing.horizontal, end = spacing.horizontal, top = 6.dp, bottom = bottomInset + 112.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.gap)
        ) {
            Text(
                text = stringResource(R.string.tools_section_modules),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 12.dp)
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.repo_title),
                    modifier = Modifier.fpaPressFeedback(),
                    summary = stringResource(R.string.tools_repo_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.icon_repo)
                    },
                    onClick = actions.openRepo
                )
                BasicComponent(
                    title = stringResource(R.string.signature_manage_title),
                    modifier = Modifier.fpaPressFeedback(),
                    summary = stringResource(R.string.tools_signature_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.icon_signature)
                    },
                    onClick = actions.openSignatures
                )
                BasicComponent(
                    title = stringResource(R.string.tools_user_manage_title),
                    modifier = Modifier.fpaPressFeedback(enabled = state.userManageAvailable),
                    summary = if (state.userManageAvailable) stringResource(R.string.tools_user_manage_summary) else stringResource(R.string.tools_user_manage_disabled_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.icon_user_manage)
                    },
                    enabled = state.userManageAvailable,
                    onClick = actions.openUsers
                )
            }

            Text(
                text = stringResource(R.string.tools_section_system),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 12.dp)
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.tools_language_title),
                    modifier = Modifier.fpaPressFeedback(),
                    summary = AppLanguage.displayName(context, languageTag, systemLanguageLabel),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_language)
                    },
                    onClick = { showLanguagePicker = true }
                )
                BasicComponent(
                    title = stringResource(R.string.tools_all_files_title),
                    modifier = Modifier.fpaPressFeedback(),
                    summary = if (state.allFilesGranted) stringResource(R.string.tools_all_files_granted_summary) else stringResource(R.string.tools_all_files_denied_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_folder)
                    },
                    onClick = actions.onOpenAllFilesSettings
                )
                BasicComponent(
                    title = stringResource(R.string.tools_shizuku_title),
                    modifier = Modifier.fpaPressFeedback(),
                    summary = when {
                        !state.shizukuEnabled -> stringResource(R.string.tools_shizuku_not_detected)
                        !state.shizukuGranted -> stringResource(R.string.tools_shizuku_unauthorized)
                        state.shizukuConnected -> stringResource(R.string.tools_shizuku_connected)
                        else -> stringResource(R.string.tools_shizuku_connecting)
                    },
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_shield)
                    },
                    onClick = actions.onShizukuClick
                )
                BasicComponent(
                    title = stringResource(R.string.tools_logs_where),
                    modifier = Modifier.fpaPressFeedback(),
                    summary = stringResource(R.string.main_logs_hint),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_tab_about)
                    },
                    onClick = actions.openLogsHint
                )
            }

            Text(
                text = stringResource(R.string.tools_section_export),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 12.dp)
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                val currentDir = exportDir
                val dirSummary = when {
                    currentDir != null -> {
                        if (currentDir.path.isNotBlank() && currentDir.path != currentDir.label) {
                            stringResource(R.string.tools_export_dir_current_format, currentDir.label, currentDir.path)
                        } else {
                            currentDir.label
                        }
                    }
                    exportDirStoredLabel.isNotBlank() -> stringResource(R.string.tools_export_dir_lost)
                    else -> stringResource(R.string.tools_export_dir_default)
                }
                BasicComponent(
                    title = stringResource(R.string.tools_export_dir_title),
                    summary = dirSummary,
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_folder)
                    },
                    modifier = Modifier.fpaPressFeedback(),
                    onClick = {
                        val target = LastPatchExport.savedTarget(context)
                        exportDir = target
                        exportDirStoredLabel = LastPatchExport.storedTargetLabel(context)
                        if (LastPatchExport.hasStoredTarget(context)) {
                            showExportDirActions = true
                        } else {
                            try {
                                exportDirPicker.launch(null)
                            } catch (t: Throwable) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.tools_export_failed_format, t.message ?: t.toString()),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.tools_export_title),
                    summary = exportInfo?.let {
                        stringResource(
                            R.string.tools_export_summary_available_format,
                            it.appName,
                            exportTimeFormat.format(Date(it.savedAt))
                        )
                    } ?: stringResource(R.string.tools_export_summary_empty),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_export)
                    },
                    modifier = Modifier.fpaPressFeedback(enabled = exportInfo != null),
                    enabled = exportInfo != null,
                    onClick = {
                        val info = LastPatchExport.read(context)
                        exportInfo = info
                        doExport(info)
                    }
                )
            }

            Text(
                text = stringResource(R.string.tools_section_backup),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 12.dp)
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.tools_backup_export_title),
                    summary = stringResource(R.string.tools_backup_export_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_export)
                    },
                    modifier = Modifier.fpaPressFeedback(),
                    onClick = {
                        try {
                            backupExportLauncher.launch(BackupManager.suggestedFileName())
                        } catch (t: Throwable) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.tools_backup_export_failed_format, t.message ?: t.toString()),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
                BasicComponent(
                    title = stringResource(R.string.tools_backup_import_title),
                    summary = stringResource(R.string.tools_backup_import_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_folder)
                    },
                    modifier = Modifier.fpaPressFeedback(),
                    onClick = {
                        try {
                            backupImportLauncher.launch(arrayOf("*/*"))
                        } catch (t: Throwable) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.tools_backup_preview_failed_format, t.message ?: t.toString()),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
            }

            Text(
                text = stringResource(R.string.tools_section_storage),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 12.dp)
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.tools_clean_cache_title),
                    modifier = Modifier.fpaPressFeedback(),
                    summary = stringResource(R.string.tools_clean_cache_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_clean_cache)
                    },
                    onClick = actions.cleanCache
                )
                BasicComponent(
                    title = stringResource(R.string.tools_clear_data_title),
                    modifier = Modifier.fpaPressFeedback(),
                    summary = stringResource(R.string.tools_clear_data_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_clear_data)
                    },
                    onClick = { showClearDataConfirm = true }
                )
            }
        }
    }

    if (showClearDataConfirm) {
        FpaMessageDialog(
            title = stringResource(R.string.tools_clear_data_title),
            message = stringResource(R.string.tools_clear_data_confirm_message),
            confirmText = stringResource(R.string.tools_clear_data_confirm),
            dismissText = stringResource(R.string.dialog_cancel),
            onConfirm = {
                showClearDataConfirm = false
                actions.clearData()
            },
            onDismiss = { showClearDataConfirm = false }
        )
    }

    if (showExportDirActions) {
        FpaActionListDialog(
            title = stringResource(R.string.tools_export_dir_dialog_title),
            options = listOf(
                stringResource(R.string.tools_export_dir_pick),
                stringResource(R.string.tools_export_dir_reset)
            ),
            onSelect = { index ->
                if (index == 0) {
                    try {
                        exportDirPicker.launch(null)
                    } catch (t: Throwable) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.tools_export_failed_format, t.message ?: t.toString()),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    LastPatchExport.clearTarget(context.applicationContext)
                    exportDir = null
                    exportDirStoredLabel = ""
                    Toast.makeText(
                        context,
                        context.getString(R.string.tools_export_dir_reset_done),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onDismiss = { showExportDirActions = false }
        )
    }

    val backupPreview = pendingBackupPreview
    val backupPreviewJson = pendingBackupJson
    if (backupPreview != null && backupPreviewJson != null) {
        val exportedAtText = if (backupPreview.exportedAt > 0L) {
            exportTimeFormat.format(Date(backupPreview.exportedAt))
        } else {
            "-"
        }
        val themeText = stringResource(
            if (backupPreview.hasTheme) R.string.tools_backup_theme_yes else R.string.tools_backup_theme_no
        )
        val previewMessage = stringResource(
            R.string.tools_backup_import_preview_message_format,
            exportedAtText,
            backupPreview.presetIncoming,
            backupPreview.presetNew,
            backupPreview.presetOverwrite,
            backupPreview.scopeTargetCount,
            themeText,
            backupPreview.configKeyCount
        )
        FpaMessageDialog(
            title = stringResource(R.string.tools_backup_import_preview_title),
            message = previewMessage,
            confirmText = stringResource(R.string.tools_backup_import_continue),
            dismissText = stringResource(R.string.dialog_cancel),
            onConfirm = {
                pendingBackupModeJson = backupPreviewJson
                pendingBackupJson = null
                pendingBackupPreview = null
            },
            onDismiss = {
                pendingBackupJson = null
                pendingBackupPreview = null
            },
            onCancel = {
                pendingBackupJson = null
                pendingBackupPreview = null
            }
        )
    }

    val modeJson = pendingBackupModeJson
    if (modeJson != null) {
        FpaActionListDialog(
            title = stringResource(R.string.tools_backup_import_mode_title),
            options = listOf(
                stringResource(R.string.tools_backup_import_mode_merge),
                stringResource(R.string.tools_backup_import_mode_replace)
            ),
            onSelect = { index ->
                pendingBackupModeJson = null
                runBackupImport(modeJson, index == 1)
            },
            onDismiss = { pendingBackupModeJson = null }
        )
    }

    if (showLanguagePicker) {
        val options = listOf(
            systemLanguageLabel,
            "English",
            "中文（简体）",
            "中文（喵喵）"
        )
        FpaActionListDialog(
            title = stringResource(R.string.language_picker_title),
            options = options,
            onSelect = { index ->
                AppLanguage.write(context, AppLanguage.TAGS.getOrElse(index) { AppLanguage.TAG_SYSTEM })
                (context as? Activity)?.recreate()
            },
            onDismiss = { showLanguagePicker = false }
        )
    }
}

@Composable
private fun ToolIcon(painter: Int) {
    Icon(
        painter = painterResource(painter),
        contentDescription = null,
        modifier = Modifier.padding(end = 12.dp, top = 2.dp).size(24.dp),
        tint = LocalAccentColor.current
    )
}
