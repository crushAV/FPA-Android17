package fpa.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.R
import `fun`.fpa.patch.AdvisorIssue
import `fun`.fpa.patch.AdvisorItem
import `fun`.fpa.patch.AdvisorReport
import `fun`.fpa.patch.AdvisorSeverity
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.PatchPreset
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun advisorTitleRes(issue: AdvisorIssue): Int = when (issue) {
    AdvisorIssue.LOW_STORAGE -> R.string.patch_advisor_issue_low_storage_title
    AdvisorIssue.LARGE_APK -> R.string.patch_advisor_issue_large_apk_title
    AdvisorIssue.ALREADY_PATCHED -> R.string.patch_advisor_issue_already_patched_title
    AdvisorIssue.SPLIT_APK -> R.string.patch_advisor_issue_split_apk_title
    AdvisorIssue.NO_SHIZUKU -> R.string.patch_advisor_issue_no_shizuku_title
    AdvisorIssue.NO_ALL_FILES -> R.string.patch_advisor_issue_no_all_files_title
    AdvisorIssue.SIGNATURE_MISSING -> R.string.patch_advisor_issue_signature_missing_title
    AdvisorIssue.EMBEDDED_WITHOUT_STANDALONE -> R.string.patch_advisor_issue_embedded_without_standalone_title
    AdvisorIssue.BYPASS_DISABLED -> R.string.patch_advisor_issue_bypass_disabled_title
    AdvisorIssue.LARGE_MODULES -> R.string.patch_advisor_issue_large_modules_title
    AdvisorIssue.EXPORT_DIR_LOST -> R.string.patch_advisor_issue_export_lost_title
}

private fun advisorDetailRes(issue: AdvisorIssue): Int = when (issue) {
    AdvisorIssue.LOW_STORAGE -> R.string.patch_advisor_issue_low_storage_detail_format
    AdvisorIssue.LARGE_APK -> R.string.patch_advisor_issue_large_apk_detail_format
    AdvisorIssue.ALREADY_PATCHED -> R.string.patch_advisor_issue_already_patched_detail
    AdvisorIssue.SPLIT_APK -> R.string.patch_advisor_issue_split_apk_detail_format
    AdvisorIssue.NO_SHIZUKU -> R.string.patch_advisor_issue_no_shizuku_detail
    AdvisorIssue.NO_ALL_FILES -> R.string.patch_advisor_issue_no_all_files_detail
    AdvisorIssue.SIGNATURE_MISSING -> R.string.patch_advisor_issue_signature_missing_detail
    AdvisorIssue.EMBEDDED_WITHOUT_STANDALONE -> R.string.patch_advisor_issue_embedded_without_standalone_detail_format
    AdvisorIssue.BYPASS_DISABLED -> R.string.patch_advisor_issue_bypass_disabled_detail
    AdvisorIssue.LARGE_MODULES -> R.string.patch_advisor_issue_large_modules_detail_format
    AdvisorIssue.EXPORT_DIR_LOST -> R.string.patch_advisor_issue_export_lost_detail
}

private fun advisorDetailText(context: android.content.Context, item: AdvisorItem): String {
    val res = advisorDetailRes(item.issue)
    return when (item.issue) {
        AdvisorIssue.LOW_STORAGE -> context.getString(res, item.arg1, item.arg2)
        AdvisorIssue.LARGE_APK,
        AdvisorIssue.SPLIT_APK,
        AdvisorIssue.EMBEDDED_WITHOUT_STANDALONE,
        AdvisorIssue.LARGE_MODULES -> context.getString(res, item.arg1)
        else -> context.getString(res)
    }
}

/** 修补配置页顶部只读体检卡片。 */
@Composable
internal fun PatchAdvisorCard(
    report: AdvisorReport,
    onApplyRecommended: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val warningColor = Color(0xFFDE8A00)
    SettingsSectionCard(title = R.string.patch_advisor_title, hint = R.string.patch_advisor_hint) {
        if (!report.hasIssues) {
            Text(
                text = context.getString(R.string.patch_advisor_ok),
                style = MiuixTheme.textStyles.body2,
                color = accent
            )
        } else {
            Text(
                text = context.getString(
                    R.string.patch_advisor_summary_format,
                    report.dangerCount + report.warningCount,
                    report.dangerCount
                ),
                style = MiuixTheme.textStyles.footnote1,
                color = if (report.dangerCount > 0) colors.error else warningColor
            )
            Spacer(Modifier.height(6.dp))
            for (item in report.items) {
                val severityColor = when (item.issue.severity) {
                    AdvisorSeverity.DANGER -> colors.error
                    AdvisorSeverity.WARNING -> warningColor
                    AdvisorSeverity.INFO -> colors.onSurfaceVariantSummary
                }
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(
                        text = "● " + context.getString(advisorTitleRes(item.issue)),
                        style = MiuixTheme.textStyles.subtitle,
                        color = severityColor
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = advisorDetailText(context, item),
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        TextButton(
            text = context.getString(R.string.patch_advisor_apply_recommended),
            onClick = onApplyRecommended,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

internal fun presetSummary(context: android.content.Context, preset: PatchPreset): String {
    val core = context.getString(hookCoreLabelRes(PatchConfig.normalizeHookCore(preset.hookCore)))
    val engine = PatchConfig.normalizeBypassEngine(preset.bypassEngine)
    val engineName = context.getString(engineNameRes(engine))
    val levels = engineLevels(engine)
    val levelLabel = levels.firstOrNull { it.first == preset.bypassType }?.let { context.getString(it.second) }
        ?: levels.firstOrNull()?.let { context.getString(it.second) }.orEmpty()
    return context.getString(R.string.patch_preset_summary_format, core, engineName, levelLabel)
}

/** 修补预设管理浮层：保存当前配置、套用、设默认与删除。 */
@Composable
internal fun PatchPresetSheet(
    presets: List<PatchPreset>,
    defaultId: String?,
    lastUsed: PatchPreset?,
    onSaveCurrent: (String) -> Unit,
    onApply: (PatchPreset) -> Unit,
    onApplyLastUsed: (PatchPreset) -> Unit,
    onSetDefault: (PatchPreset) -> Unit,
    onDelete: (PatchPreset) -> Unit,
    onRename: (PatchPreset, String) -> Unit,
    onClone: (PatchPreset) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val spacing = LocalUiSpacing.current
    var nameInput by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<PatchPreset?>(null) }
    var renameTargetId by remember { mutableStateOf<String?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf(false) }

    FpaSheet(title = context.getString(R.string.patch_preset_sheet_title), onClose = onClose) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.horizontal, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.listGap)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    TextField(
                        value = nameInput,
                        onValueChange = {
                            nameInput = it
                            nameError = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = context.getString(R.string.patch_preset_name_label),
                        singleLine = true
                    )
                    if (nameError) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = context.getString(R.string.patch_preset_name_required),
                            style = MiuixTheme.textStyles.footnote2,
                            color = colors.error
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val clean = PatchPreset.normalizeName(nameInput)
                            if (clean.isEmpty()) {
                                nameError = true
                            } else {
                                onSaveCurrent(clean)
                                nameInput = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = context.getString(R.string.patch_preset_save_current),
                            style = MiuixTheme.textStyles.button
                        )
                    }
                }
            }

            Text(
                text = context.getString(R.string.patch_preset_last_used_title),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = lastUsed?.let { it.name.ifEmpty { context.getString(R.string.patch_preset_last_used_title) } }
                                ?: context.getString(R.string.patch_preset_last_used_none),
                            style = MiuixTheme.textStyles.subtitle,
                            color = colors.onSurface
                        )
                        if (lastUsed != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = presetSummary(context, lastUsed),
                                style = MiuixTheme.textStyles.footnote2,
                                color = colors.onSurfaceVariantSummary
                            )
                        }
                    }
                    if (lastUsed != null) {
                        TextButton(
                            text = context.getString(R.string.patch_preset_apply_last_used),
                            onClick = { onApplyLastUsed(lastUsed) }
                        )
                    }
                }
            }

            Text(
                text = context.getString(R.string.patch_preset_sheet_title),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            if (presets.isEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = context.getString(R.string.patch_preset_sheet_empty),
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            } else {
                for (preset in presets) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            if (renameTargetId == preset.id) {
                                TextField(
                                    value = renameInput,
                                    onValueChange = {
                                        renameInput = it
                                        renameError = false
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = context.getString(R.string.patch_preset_name_label),
                                    singleLine = true
                                )
                                if (renameError) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = context.getString(R.string.patch_preset_name_required),
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = colors.error
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    TextButton(
                                        text = context.getString(R.string.common_save),
                                        onClick = {
                                            val clean = PatchPreset.normalizeName(renameInput)
                                            if (clean.isEmpty()) {
                                                renameError = true
                                            } else {
                                                onRename(preset, clean)
                                                renameTargetId = null
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        text = context.getString(R.string.dialog_cancel),
                                        onClick = {
                                            renameTargetId = null
                                            renameError = false
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = preset.name,
                                        style = MiuixTheme.textStyles.subtitle,
                                        color = colors.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (preset.id == defaultId) {
                                        Text(
                                            text = context.getString(R.string.patch_preset_default_badge),
                                            style = MiuixTheme.textStyles.footnote2,
                                            color = accent
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = presetSummary(context, preset),
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = colors.onSurfaceVariantSummary
                                )
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    TextButton(
                                        text = context.getString(R.string.patch_preset_apply),
                                        onClick = { onApply(preset) },
                                        modifier = Modifier.weight(1.3f)
                                    )
                                    TextButton(
                                        text = context.getString(R.string.patch_preset_set_default),
                                        onClick = { onSetDefault(preset) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        text = context.getString(R.string.patch_preset_delete),
                                        onClick = { pendingDelete = preset },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    TextButton(
                                        text = context.getString(R.string.patch_preset_rename),
                                        onClick = {
                                            renameTargetId = preset.id
                                            renameInput = preset.name
                                            renameError = false
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        text = context.getString(R.string.patch_preset_clone),
                                        onClick = { onClone(preset) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    pendingDelete?.let { preset ->
        FpaMessageDialog(
            title = context.getString(R.string.patch_preset_delete_confirm_title),
            message = context.getString(R.string.patch_preset_delete_confirm_format, preset.name),
            confirmText = context.getString(R.string.patch_preset_delete),
            dismissText = context.getString(R.string.dialog_cancel),
            onConfirm = {
                onDelete(preset)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
            onCancel = { pendingDelete = null }
        )
    }
}
