package fpa.ui.pages

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import fpa.ui.components.SegmentedControl
import fpa.ui.components.SwitchRow
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.R
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.SignConfig
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Hook 核心选择器（LSPlant / LSPlant 无内联 / Pine），供配置页卡片与悬浮玻璃胶囊共用。 */
@Composable
internal fun HookCoreSelector(
    hookCore: Int,
    onHookCoreChange: (Int) -> Unit
) {
    val context = LocalContext.current
    SegmentedControl(
        options = listOf(
            context.getString(R.string.patch_hook_core_lsplant),
            context.getString(R.string.patch_hook_core_lsplant_noinline),
            context.getString(R.string.patch_hook_core_pine)
        ),
        selectedIndex = when (hookCore) {
            PatchConfig.HOOK_CORE_PINE -> 2
            PatchConfig.HOOK_CORE_LSPLANT_NOINLINE -> 1
            else -> 0
        },
        onSelect = { index ->
            onHookCoreChange(
                when (index) {
                    2 -> PatchConfig.HOOK_CORE_PINE
                    1 -> PatchConfig.HOOK_CORE_LSPLANT_NOINLINE
                    else -> PatchConfig.HOOK_CORE_LSPLANT
                }
            )
        }
    )
}

/** Hook 核心选择卡片（LSPlant / LSPlant 无内联 / Pine）。 */
@Composable
internal fun HookCoreSection(
    hookCore: Int,
    onHookCoreChange: (Int) -> Unit
) {
    SettingsSectionCard(title = R.string.patch_hook_core, hint = R.string.patch_core_section_hint) {
        HookCoreSelector(hookCore = hookCore, onHookCoreChange = onHookCoreChange)
    }
}

/** 过签方案选择器：引擎、说明与档位，供配置页卡片与悬浮玻璃胶囊共用。 */
@Composable
internal fun BypassSelector(
    engine: Int,
    bypassType: Int,
    onEngineChange: (Int) -> Unit,
    onBypassTypeChange: (Int) -> Unit,
    compact: Boolean = false
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val levels = engineLevels(engine)
    val levelLabels = levels.map { context.getString(it.second) }
    val levelIndex = levels.indexOfFirst { it.first == bypassType }.let { if (it < 0) 0 else it }
    if (!compact) {
        Text(
            text = context.getString(R.string.patch_bypass_engine),
            style = MiuixTheme.textStyles.footnote2,
            color = colors.onSurfaceVariantSummary
        )
        Spacer(Modifier.height(6.dp))
    }
    SegmentedControl(
        options = listOf(
            context.getString(R.string.patch_bypass_engine_fpa),
            context.getString(R.string.patch_bypass_engine_npatch),
            context.getString(R.string.patch_bypass_engine_xpatch),
            context.getString(R.string.patch_bypass_engine_gotbinder)
        ),
        selectedIndex = when (engine) {
            PatchConfig.BYPASS_ENGINE_NPATCH -> 1
            PatchConfig.BYPASS_ENGINE_XPATCH -> 2
            PatchConfig.BYPASS_ENGINE_GOTBINDER -> 3
            else -> 0
        },
        onSelect = { index ->
            val newEngine = when (index) {
                1 -> PatchConfig.BYPASS_ENGINE_NPATCH
                2 -> PatchConfig.BYPASS_ENGINE_XPATCH
                3 -> PatchConfig.BYPASS_ENGINE_GOTBINDER
                else -> PatchConfig.BYPASS_ENGINE_FPA
            }
            onEngineChange(newEngine)
        }
    )
    if (!compact) {
        Spacer(Modifier.height(6.dp))
        Text(
            text = context.getString(engineHintRes(engine)),
            style = MiuixTheme.textStyles.footnote2,
            color = colors.onSurfaceVariantSummary
        )
        Spacer(Modifier.height(12.dp))
    } else {
        Spacer(Modifier.height(8.dp))
    }
    Text(
        text = context.getString(R.string.patch_bypass_level),
        style = MiuixTheme.textStyles.footnote2,
        color = colors.onSurfaceVariantSummary
    )
    Spacer(Modifier.height(6.dp))
    SegmentedControl(
        options = levelLabels,
        selectedIndex = levelIndex,
        onSelect = { index ->
            val picked = levels.getOrNull(index)?.first ?: return@SegmentedControl
            onBypassTypeChange(picked)
        }
    )
}

/** 过签方案卡片：引擎选择、引擎说明与档位选择。 */
@Composable
internal fun BypassSection(
    engine: Int,
    bypassType: Int,
    onEngineChange: (Int) -> Unit,
    onBypassTypeChange: (Int) -> Unit
) {
    SettingsSectionCard(title = R.string.patch_bypass_scheme, hint = R.string.patch_bypass_section_hint) {
        BypassSelector(
            engine = engine,
            bypassType = bypassType,
            onEngineChange = onEngineChange,
            onBypassTypeChange = onBypassTypeChange,
            compact = false
        )
    }
}

/** 签名与打包卡片：重打包签名、预置官方 APK 与打包后版本号。 */
@Composable
internal fun SigningSection(
    selectedSignName: String,
    extraApkPath: String?,
    versionCodeText: String,
    versionCodeError: String?,
    onVersionCodeChange: (String) -> Unit,
    onPickSign: () -> Unit,
    onPickPrebuilt: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    SettingsSectionCard(title = R.string.patch_signing_section, hint = R.string.patch_signing_section_hint) {
        ValueRow(
            label = context.getString(R.string.patch_signature_row_label),
            value = if (selectedSignName.isEmpty()) context.getString(R.string.patch_signature_none_selected) else selectedSignName,
            onClick = onPickSign
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.onSurfaceVariantSummary.copy(alpha = 0.12f))
        )
        ValueRow(
            label = context.getString(R.string.patch_prebuilt_row_label),
            value = if (extraApkPath.isNullOrEmpty()) {
                context.getString(R.string.patch_status_unused)
            } else {
                context.getString(R.string.patch_status_used)
            },
            onClick = onPickPrebuilt
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.onSurfaceVariantSummary.copy(alpha = 0.12f))
        )
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = context.getString(R.string.patch_change_version_code),
                style = MiuixTheme.textStyles.body2,
                color = colors.onSurface
            )
            Spacer(Modifier.height(8.dp))
            TextField(
                value = versionCodeText,
                onValueChange = onVersionCodeChange,
                modifier = Modifier.fillMaxWidth(),
                label = context.getString(R.string.patch_version_row_label),
                singleLine = true
            )
            val error = versionCodeError
            if (error != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = error,
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.error
                )
            }
        }
    }
}

/** 高级选项：可展开的开关组（动态加载主进程、注入文件提供器）。 */
@Composable
internal fun AdvancedSection(
    expanded: Boolean,
    onToggle: () -> Unit,
    useDynamicLoader: Boolean,
    onUseDynamicLoaderChange: (Boolean) -> Unit,
    injectFileProvider: Boolean,
    onInjectFileProviderChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    Card(modifier = Modifier.fillMaxWidth(), onClick = onToggle) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = context.getString(R.string.patch_advanced_section),
                style = MiuixTheme.textStyles.title4,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (expanded) context.getString(R.string.common_collapse) else context.getString(R.string.common_expand),
                style = MiuixTheme.textStyles.footnote2,
                color = accent
            )
        }
    }
    if (expanded) {
        Spacer(Modifier.height(6.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                SwitchRow(
                    title = context.getString(R.string.patch_dynamic_load_main_process),
                    summary = context.getString(R.string.patch_options_section_hint),
                    checked = useDynamicLoader,
                    onCheckedChange = onUseDynamicLoaderChange
                )
                SwitchRow(
                    title = context.getString(R.string.patch_inject_file_provider),
                    summary = context.getString(R.string.patch_inject_file_provider),
                    checked = injectFileProvider,
                    onCheckedChange = onInjectFileProviderChange
                )
            }
        }
    }
}

/** 补丁形态卡片：独立模式开关与内置模块入口。 */
@Composable
internal fun StandaloneSection(
    standalone: Boolean,
    onStandaloneChange: (Boolean) -> Unit,
    embedSummary: String,
    embeddedEmpty: Boolean,
    onScanModules: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = context.getString(R.string.patch_standalone_section),
                style = MiuixTheme.textStyles.title4,
                color = colors.onSurface
            )
            Spacer(Modifier.height(10.dp))
            SwitchRow(
                title = context.getString(R.string.patch_standalone_title),
                summary = context.getString(R.string.patch_standalone_hint),
                checked = standalone,
                onCheckedChange = onStandaloneChange
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onScanModules,
                enabled = standalone,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = context.getString(R.string.patch_embed_modules_title),
                    style = MiuixTheme.textStyles.button
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = context.getString(R.string.patch_embed_modules_hint),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = embedSummary,
                style = MiuixTheme.textStyles.body2,
                color = if (embeddedEmpty) colors.onSurfaceVariantSummary else accent
            )
        }
    }
}

/** 重打包签名选择浮层。 */
@Composable
internal fun SignPickerSheet(
    signConfigs: List<SignConfig>,
    signIndex: Int,
    onPick: (Int) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val spacing = LocalUiSpacing.current
    FpaSheet(title = context.getString(R.string.patch_sign_picker_title), onClose = onClose) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.horizontal, vertical = 6.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    signConfigs.forEachIndexed { index, sign ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(index) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = sign.name ?: "",
                                    style = MiuixTheme.textStyles.subtitle,
                                    color = colors.onSurface
                                )
                                if (!sign.alias.isNullOrEmpty()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = context.getString(R.string.patch_sign_alias_format, sign.alias),
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = colors.onSurfaceVariantSummary
                                    )
                                }
                            }
                            if (index == signIndex) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = context.getString(R.string.common_selected),
                                    modifier = Modifier.size(20.dp),
                                    tint = accent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 内置模块多选浮层。 */
@Composable
internal fun EmbedModulesSheet(
    choices: List<ModuleChoice>,
    initialPicked: Set<String>,
    onConfirm: (Set<String>) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val spacing = LocalUiSpacing.current
    val picked = remember(choices) {
        mutableStateListOf<String>().apply { addAll(initialPicked) }
    }
    var query by remember { mutableStateOf("") }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    FpaSheet(
        title = context.getString(R.string.patch_embed_modules_pick_title),
        onClose = onClose
    ) {
      Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.horizontal, vertical = 6.dp)
                .padding(bottom = navBottom + 84.dp)
        ) {
            TextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                label = context.getString(R.string.module_scope_search_hint),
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
                                text = context.getString(R.string.common_clear),
                                style = MiuixTheme.textStyles.footnote1,
                                color = accent
                            )
                        }
                    }
                } else null
            )
            val trimmedQuery = query.trim()
            val orderedChoices = choices.sortedWith(
                compareByDescending<ModuleChoice> { it.recommended }
                    .thenBy { it.label.lowercase() }
            )
            val visibleChoices = if (trimmedQuery.isEmpty()) {
                orderedChoices
            } else {
                orderedChoices.filter {
                    it.label.contains(trimmedQuery, ignoreCase = true) ||
                        it.info.packageName.contains(trimmedQuery, ignoreCase = true) ||
                        it.version.contains(trimmedQuery, ignoreCase = true)
                }
            }
            if (visibleChoices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = context.getString(R.string.empty_no_match),
                        style = MiuixTheme.textStyles.body2,
                        color = colors.onSurfaceVariantSummary
                    )
                }
            } else {
                visibleChoices.forEach { choice ->
                    val pkg = choice.info.packageName
                    val checked = picked.contains(pkg)
                    // 与模块作用域页共用卡片样式：点卡片打开模块设置页/主页，右侧开关负责勾选
                    ModuleListCard(
                        icon = choice.icon,
                        title = choice.label,
                        infoText = "$pkg · ${choice.version}",
                        description = choice.info.desc,
                        recommended = choice.recommended,
                        onClick = { launchSpecificActivityOrMain(context, pkg) },
                        modifier = Modifier.padding(bottom = 6.dp),
                        trailing = {
                            Switch(
                                checked = checked,
                                onCheckedChange = { enable ->
                                    if (enable) {
                                        if (!picked.contains(pkg)) picked.add(pkg)
                                    } else {
                                        picked.remove(pkg)
                                    }
                                }
                            )
                        }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        // 悬浮胶囊确认键：固定在底部安全区上方，列表滚动时始终可见且不遮挡最后一项。
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 24.dp, end = 24.dp, bottom = navBottom + 14.dp)
        ) {
            Row(
                modifier = Modifier
                    .shadow(10.dp, RoundedCornerShape(percent = 50), clip = false)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(accent)
                    .clickable { onConfirm(picked.toSet()) }
                    .padding(horizontal = 30.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = context.getString(R.string.patch_embed_modules_confirm_format, picked.size),
                    style = MiuixTheme.textStyles.button,
                    color = Color.White
                )
            }
        }
      }
    }
}

/** Patch 进度浮层：阶段列表 + 安装 / 导出 / 关闭操作。 */
@Composable
internal fun PatchProgressSheet(
    title: String,
    message: String,
    stages: List<PatchStage>,
    done: Boolean,
    ok: Boolean,
    onInstall: () -> Unit,
    onCopyToDownload: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val spacing = LocalUiSpacing.current
    FpaSheet(
        title = title,
        subtitle = message,
        onClose = { if (done) onClose() },
        dismissable = done
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.horizontal, vertical = 6.dp)
        ) {
            stages.forEach { stage ->
                StageCard(stage = stage)
                Spacer(Modifier.height(spacing.listGap))
            }
            Spacer(Modifier.height(8.dp))
            if (done && ok) {
                Button(onClick = onInstall, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = context.getString(R.string.patch_install),
                        style = MiuixTheme.textStyles.button
                    )
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = onCopyToDownload, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = context.getString(R.string.patch_copy_to_download),
                        style = MiuixTheme.textStyles.button
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            TextButton(
                text = when {
                    done && ok -> context.getString(R.string.common_done)
                    done -> context.getString(R.string.common_close)
                    else -> context.getString(R.string.common_processing)
                },
                onClick = { if (done) onClose() },
                enabled = done,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(
                Modifier.height(
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp
                )
            )
        }
    }
}
