package fpa.ui.screens

import android.app.Activity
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
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.R
import `fun`.fpa.utils.AppLanguage
import fpa.ui.MainActions
import fpa.ui.MainUiState
import fpa.ui.pages.FpaActionListDialog
import fpa.ui.pages.FpaMessageDialog
import androidx.compose.ui.res.stringResource

@Composable
fun ToolsScreen(state: MainUiState, actions: MainActions) {
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val accent = LocalAccentColor.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val context = LocalContext.current
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showClearDataConfirm by remember { mutableStateOf(false) }
    val languageTag = AppLanguage.read(context)
    val systemLanguageLabel = stringResource(R.string.language_system)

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
                    summary = stringResource(R.string.tools_repo_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.icon_repo)
                    },
                    onClick = actions.openRepo
                )
                BasicComponent(
                    title = stringResource(R.string.signature_manage_title),
                    summary = stringResource(R.string.tools_signature_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.icon_signature)
                    },
                    onClick = actions.openSignatures
                )
                BasicComponent(
                    title = stringResource(R.string.tools_user_manage_title),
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
                    summary = AppLanguage.displayName(context, languageTag, systemLanguageLabel),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_language)
                    },
                    onClick = { showLanguagePicker = true }
                )
                BasicComponent(
                    title = stringResource(R.string.tools_all_files_title),
                    summary = if (state.allFilesGranted) stringResource(R.string.tools_all_files_granted_summary) else stringResource(R.string.tools_all_files_denied_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_folder)
                    },
                    onClick = actions.onOpenAllFilesSettings
                )
                BasicComponent(
                    title = stringResource(R.string.tools_shizuku_title),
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
                    summary = stringResource(R.string.main_logs_hint),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_tab_about)
                    },
                    onClick = actions.openLogsHint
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
                    summary = stringResource(R.string.tools_clean_cache_summary),
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_clean_cache)
                    },
                    onClick = actions.cleanCache
                )
                BasicComponent(
                    title = stringResource(R.string.tools_clear_data_title),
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
