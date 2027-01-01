package fpa.ui.pages

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fpa.ui.components.SegmentedControl
import fpa.ui.components.SwitchRow
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.FPAApp
import `fun`.fpa.R
import `fun`.fpa.RemoteInstallResult
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.patcher.AppPatchHandler
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.SignConfig
import `fun`.fpa.provider.IAppInfoProvider
import `fun`.fpa.provider.SignatureProvider
import `fun`.fpa.utils.ConfigUtils
import `fun`.fpa.utils.DataUtils
import `fun`.fpa.utils.FileUtils
import `fun`.fpa.utils.PMUtils
import `fun`.fpa.utils.SystemFileSelector
import `fun`.fpa.utils.async.Async
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 描述单个 Patch 阶段的实时状态。 */
private class PatchStage(val id: Int, val title: String, initialStatus: Int) {
    var status by mutableStateOf(initialStatus)
}

private data class ModuleChoice(
    val info: AppHelper.ModuleAppInfo,
    val label: String,
    val version: String
)

/**
 * Patch 配置页（原来的 AppPatchConfigActivity）：
 * Hook 核心 / 过签引擎与档位 / 签名与打包 / 高级选项 / 补丁形态，以及内嵌的 Patch 进度浮层。
 */
@Composable
fun PatchConfigScreen(
    config: PatchConfig,
    resumeTick: Int,
    onBack: () -> Unit,
    onPatched: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val spacing = LocalUiSpacing.current
    val pm = context.packageManager
    val packageInfo = remember { pm.getPackageArchiveInfo(config.sourceApkPath ?: "", 0) }
    val appInfo = packageInfo?.applicationInfo

    if (packageInfo == null || appInfo == null) {
        FpaPage(title = context.getString(R.string.patch_config_title), onBack = onBack) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = context.getString(R.string.patch_parse_apk_failed),
                    style = MiuixTheme.textStyles.body2,
                    color = colors.onSurfaceVariantSummary
                )
            }
        }
        return
    }

    appInfo.sourceDir = config.sourceApkPath
    appInfo.publicSourceDir = config.sourceApkPath
    val appLabel = remember { appInfo.loadLabel(pm).toString() }
    val versionName = packageInfo.versionName ?: ""

    var hookCore by remember { mutableStateOf(PatchConfig.normalizeHookCore(config.hook_core)) }
    var engine by remember { mutableStateOf(PatchConfig.normalizeBypassEngine(config.bypass_sign_engine)) }
    var bypassType by remember {
        mutableStateOf(PatchConfig.coerceBypassType(engine, config.bypass_sign_type))
    }
    var injectFileProvider by remember { mutableStateOf(config.inject_file_provider) }
    var useDynamicLoader by remember { mutableStateOf(config.useDynamicLoader) }
    var standalone by remember { mutableStateOf(config.standalone) }
    var versionCodeText by remember { mutableStateOf(packageInfo.longVersionCode.toString()) }
    var versionCodeError by remember { mutableStateOf<String?>(null) }
    var signConfigs by remember { mutableStateOf(SignatureProvider.getSignatures()) }
    var signIndex by remember {
        mutableStateOf(clampSignIndex(ConfigUtils.readInt("useSignConfig", 0), signConfigs.size))
    }
    var extraApkPath by remember { mutableStateOf(config.extra_app_apk_path) }
    val embedded = remember {
        mutableStateListOf<PatchConfig.EmbeddedModule>().apply { addAll(config.embeddedModules) }
    }
    var advancedExpanded by remember { mutableStateOf(false) }
    var showSignatureMissing by remember { mutableStateOf(false) }
    var showSignPicker by remember { mutableStateOf(false) }
    var showPrebuiltPicker by remember { mutableStateOf(false) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }
    var showExitConfirm by remember { mutableStateOf(false) }

    // 模块选择
    var moduleChoices by remember { mutableStateOf<List<ModuleChoice>?>(null) }
    val pickedModules = remember { mutableStateListOf<String>() }

    // Patch 进度
    val stages = remember { mutableStateListOf<PatchStage>() }
    var showProgress by remember { mutableStateOf(false) }
    var patchRunning by remember { mutableStateOf(false) }
    var patchDone by remember { mutableStateOf(false) }
    var patchOk by remember { mutableStateOf(false) }
    var patchTerminal by remember { mutableStateOf(false) }
    var patchTitle by remember { mutableStateOf("") }
    var patchMessage by remember { mutableStateOf("") }
    var activeConfig by remember { mutableStateOf<PatchConfig?>(null) }
    var installConflict by remember { mutableStateOf(false) }

    LaunchedEffect(resumeTick) {
        signConfigs = SignatureProvider.getSignatures()
        if (signIndex >= signConfigs.size) signIndex = 0
        if (signConfigs.isEmpty()) showSignatureMissing = true
    }

    val levels = engineLevels(engine)
    val levelLabels = levels.map { context.getString(it.second) }
    val levelIndex = levels.indexOfFirst { it.first == bypassType }.let { if (it < 0) 0 else it }
    val selectedSignName = signConfigs.getOrNull(signIndex)?.name ?: ""
    val coreName = context.getString(hookCoreLabelRes(hookCore))
    val engineName = context.getString(engineNameRes(engine))
    val levelName = levelLabels.getOrElse(levelIndex) { "" }
    val summary = context.getString(R.string.patch_summary_format, coreName, engineName, levelName, selectedSignName)
    val embedSummary = if (embedded.isEmpty()) {
        context.getString(R.string.patch_embed_modules_empty)
    } else {
        context.getString(
            R.string.patch_embed_modules_count_format,
            embedded.size,
            embedded.joinToString(context.getString(R.string.patch_embed_modules_summary_join)) { it.packageName }
        )
    }

    val main = remember { Handler(Looper.getMainLooper()) }

    fun runPatch(pc: PatchConfig) {
        val subtitle = context.getString(R.string.patch_progress_dialog_subtitle)
        Thread {
            val writer = object : Writer() {
                override fun write(cbuf: CharArray, off: Int, len: Int) {
                    val message = extractProgressMessage(String(cbuf, off, len))
                    if (message != null) {
                        main.post { if (!patchTerminal) patchMessage = message }
                    }
                }

                override fun flush() {}
                override fun close() {}
            }
            val listener = AppPatchHandler.PatchProgressListener { stage, status, detail ->
                main.post {
                    val item = stages.firstOrNull { it.id == stage }
                    if (item != null) item.status = status
                    when (status) {
                        AppPatchHandler.STAGE_STATUS_RUNNING -> {
                            val title = context.getString(
                                R.string.patch_progress_summary_running_format,
                                item?.title ?: ""
                            )
                            patchTitle = title
                        }
                        AppPatchHandler.STAGE_STATUS_FAILED -> {
                            patchTerminal = true
                            patchTitle = context.getString(R.string.patch_progress_failed_title)
                            patchMessage = if (detail.isNullOrEmpty()) subtitle else detail
                        }
                    }
                }
            }
            val handler = AppPatchHandler(pc, PrintWriter(writer), listener)
            val ok = handler.startPatch()
            main.post {
                patchRunning = false
                patchDone = true
                patchTerminal = true
                patchOk = ok
                if (ok) {
                    patchTitle = context.getString(R.string.patch_progress_success_title)
                    patchMessage = context.getString(R.string.patch_progress_success_message)
                } else {
                    if (patchTitle != context.getString(R.string.patch_progress_failed_title)) {
                        patchTitle = context.getString(R.string.patch_progress_failed_title)
                        patchMessage = context.getString(R.string.patch_progress_failed_message)
                    }
                }
            }
        }.start()
    }

    fun beginPatch() {
        val text = versionCodeText.trim()
        val newVersionCode = text.toLongOrNull()
        if (newVersionCode == null || newVersionCode < 1 || newVersionCode > 2100000000L) {
            versionCodeError = context.getString(R.string.patch_invalid_version_code)
            return
        }
        versionCodeError = null
        val sign = signConfigs.getOrNull(signIndex)
        if (sign == null) {
            showSignatureMissing = true
            return
        }
        val pc = PatchConfig().apply {
            sourceApkPath = config.sourceApkPath
            splitApkPaths = config.splitApkPaths
            hook_core = hookCore
            bypass_sign_engine = engine
            bypass_sign_type = PatchConfig.coerceBypassType(engine, bypassType)
            inject_file_provider = injectFileProvider
            useDynamicLoader = useDynamicLoader
            standalone = standalone
            extra_app_apk_path = extraApkPath
            packageName = appInfo.packageName
            targetApkPath = context.cacheDir.absolutePath + "/" + appInfo.packageName + ".apk"
            signaturePath = sign
            real_version_code = packageInfo.longVersionCode
            patch_version_code = newVersionCode
        }
        pc.embeddedModules.clear()
        pc.embeddedModules.addAll(embedded)
        activeConfig = pc

        stages.clear()
        stages.add(
            PatchStage(
                AppPatchHandler.STAGE_PREPARE_APK,
                context.getString(R.string.patch_progress_stage_prepare_apk),
                AppPatchHandler.STAGE_STATUS_PENDING
            )
        )
        stages.add(
            PatchStage(
                AppPatchHandler.STAGE_PATCH_MANIFEST,
                context.getString(R.string.patch_progress_stage_patch_manifest),
                AppPatchHandler.STAGE_STATUS_PENDING
            )
        )
        stages.add(
            PatchStage(
                AppPatchHandler.STAGE_READ_SIGNATURE,
                context.getString(R.string.patch_progress_stage_read_signature),
                AppPatchHandler.STAGE_STATUS_PENDING
            )
        )
        stages.add(
            PatchStage(
                AppPatchHandler.STAGE_BUILD_TARGET_APK,
                context.getString(R.string.patch_progress_stage_build_target_apk),
                AppPatchHandler.STAGE_STATUS_PENDING
            )
        )
        if (!config.splitApkPaths.isNullOrEmpty()) {
            stages.add(
                PatchStage(
                    AppPatchHandler.STAGE_SIGN_SPLIT_APK,
                    context.getString(R.string.patch_progress_stage_sign_split_apk),
                    AppPatchHandler.STAGE_STATUS_PENDING
                )
            )
        }

        patchDone = false
        patchOk = false
        patchTerminal = false
        patchTitle = context.getString(R.string.patch_progress_dialog_title)
        patchMessage = context.getString(R.string.patch_progress_dialog_subtitle)
        showProgress = true
        patchRunning = true
        runPatch(pc)
    }

    fun closeProgress() {
        showProgress = false
        patchRunning = false
        val ok = patchOk
        activeConfig?.let { removePatchCache() }
        activeConfig = null
        if (ok) onPatched()
    }

    fun requestInstall() {
        val pc = activeConfig ?: return
        val apkSign = PMUtils.getApkSign(context, pc.targetApkPath)
        val installSign = PMUtils.getInstallSign(context, pc.packageName)
        if (installSign.isNullOrEmpty() || installSign == apkSign) {
            doInstall(context, pc) { message -> noticeMessage = message }
        } else {
            installConflict = true
        }
    }

    fun scanModules() {
        Async.runLoading(context) { operator ->
            operator.setText("正在扫描已安装模块…")
            val result = ArrayList<ModuleChoice>()
            try {
                val provider = IAppInfoProvider.checkAndGetProvider(context)
                for (app in provider.queryAllAppInfo()) {
                    try {
                        val info = AppHelper.checkIsXposedModule(app)
                        if (info != null && !info.apkPath.isNullOrEmpty()) {
                            val appInfo2 = provider.queryAppInfoByPackageName(info.packageName)
                            result.add(
                                ModuleChoice(
                                    info = info,
                                    label = appInfo2?.name ?: info.packageName,
                                    version = "${appInfo2?.versionName ?: ""} (${appInfo2?.versionCode ?: 0})"
                                )
                            )
                        }
                    } catch (t: Throwable) {
                        // 单个模块解析失败不影响其它模块
                    }
                }
            } catch (t: Throwable) {
                Async.runOnUi {
                    noticeMessage = context.getString(R.string.patch_embed_modules_scan_failed)
                }
                return@runLoading
            }
            Async.runOnUi {
                if (result.isEmpty()) {
                    noticeMessage = context.getString(R.string.patch_embed_modules_none_installed)
                } else {
                    pickedModules.clear()
                    for (module in embedded) pickedModules.add(module.packageName)
                    moduleChoices = result
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val scroll = rememberScrollState()
        FpaPage(
            title = appLabel,
            subtitle = context.getString(R.string.patch_page_subtitle_format, appInfo.packageName, versionName),
            onBack = {
                if (!patchRunning) showExitConfirm = true
            }
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(horizontal = spacing.horizontal)
            ) {
                // Hook 核心
                SettingsSectionCard(title = R.string.patch_hook_core, hint = R.string.patch_core_section_hint) {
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
                            hookCore = when (index) {
                                2 -> PatchConfig.HOOK_CORE_PINE
                                1 -> PatchConfig.HOOK_CORE_LSPLANT_NOINLINE
                                else -> PatchConfig.HOOK_CORE_LSPLANT
                            }
                        }
                    )
                }

                Spacer(Modifier.height(spacing.listGap))

                // 过签方案
                SettingsSectionCard(title = R.string.patch_bypass_scheme, hint = R.string.patch_bypass_section_hint) {
                    Text(
                        text = context.getString(R.string.patch_bypass_engine),
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary
                    )
                    Spacer(Modifier.height(6.dp))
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
                            engine = newEngine
                            bypassType = PatchConfig.coerceBypassType(newEngine, bypassType)
                            ConfigUtils.writeInt("bypassSignEngine", newEngine)
                        }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = context.getString(engineHintRes(engine)),
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary
                    )
                    Spacer(Modifier.height(12.dp))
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
                            bypassType = picked
                        }
                    )
                }

                Spacer(Modifier.height(spacing.listGap))

                // 签名与打包
                SettingsSectionCard(title = R.string.patch_signing_section, hint = R.string.patch_signing_section_hint) {
                    ValueRow(
                        label = context.getString(R.string.patch_signature_row_label),
                        value = if (selectedSignName.isEmpty()) "未选择" else selectedSignName,
                        onClick = { showSignPicker = true }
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
                        onClick = { showPrebuiltPicker = true }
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
                            onValueChange = {
                                versionCodeText = it
                                versionCodeError = null
                            },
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
                                color = colors.primary
                            )
                        }
                    }
                }

                Spacer(Modifier.height(spacing.listGap))

                // 高级选项
                Card(modifier = Modifier.fillMaxWidth(), onClick = { advancedExpanded = !advancedExpanded }) {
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
                            text = if (advancedExpanded) "收起" else "展开",
                            style = MiuixTheme.textStyles.footnote2,
                            color = accent
                        )
                    }
                }
                if (advancedExpanded) {
                    Spacer(Modifier.height(6.dp))
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            SwitchRow(
                                title = context.getString(R.string.patch_dynamic_load_main_process),
                                summary = context.getString(R.string.patch_options_section_hint),
                                checked = useDynamicLoader,
                                onCheckedChange = { useDynamicLoader = it }
                            )
                            SwitchRow(
                                title = context.getString(R.string.patch_inject_file_provider),
                                summary = context.getString(R.string.patch_inject_file_provider),
                                checked = injectFileProvider,
                                onCheckedChange = { injectFileProvider = it }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(spacing.listGap))

                // 补丁形态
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
                            onCheckedChange = { checked ->
                                standalone = checked
                                if (!checked) {
                                    embedded.clear()
                                    pickedModules.clear()
                                }
                            }
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { scanModules() },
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
                            color = if (embedded.isEmpty()) colors.onSurfaceVariantSummary else accent
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }

            // 底部摘要 + 开始按钮
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.horizontal, vertical = 8.dp)
            ) {
                Text(
                    text = summary,
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { beginPatch() }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = context.getString(R.string.patch_start_button),
                        style = MiuixTheme.textStyles.button
                    )
                }
            }
        }

        if (showProgress) {
            FpaSheet(
                title = patchTitle,
                subtitle = patchMessage,
                onClose = { if (patchDone) closeProgress() }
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
                    if (patchDone && patchOk) {
                        Button(onClick = { requestInstall() }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = context.getString(R.string.patch_install),
                                style = MiuixTheme.textStyles.button
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            activeConfig?.let { pc -> copyPatchToDownload(context, pc) { msg -> noticeMessage = msg } }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "复制到 Download",
                                style = MiuixTheme.textStyles.button
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    TextButton(
                        text = if (patchDone && patchOk) "完成" else if (patchDone) "关闭" else "正在处理…",
                        onClick = { if (patchDone) closeProgress() },
                        enabled = patchDone,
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

        if (showSignPicker) {
            FpaSheet(title = "选择使用的重打包签名", onClose = { showSignPicker = false }) {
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
                                        .clickable {
                                            signIndex = index
                                            ConfigUtils.writeInt("useSignConfig", index)
                                            showSignPicker = false
                                        }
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
                                                text = "别名：${sign.alias}",
                                                style = MiuixTheme.textStyles.footnote2,
                                                color = colors.onSurfaceVariantSummary
                                            )
                                        }
                                    }
                                    if (index == signIndex) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_check),
                                            contentDescription = "已选择",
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

        if (showPrebuiltPicker) {
            FpaActionListDialog(
                title = context.getString(R.string.patch_prebuilt_apk_action_title),
                options = listOf("选择Apk", "关闭预置APK"),
                onSelect = { which ->
                    if (which == 0) {
                        SystemFileSelector.selectFiles(
                            context.getString(R.string.patch_select_apk_for_signature),
                            "application/vnd.android.package-archive"
                        ) { file ->
                            val cachePath = context.cacheDir.absolutePath + "/sign_temp.apk"
                            try {
                                val input = context.contentResolver.openInputStream(file.uri)
                                if (input == null) throw IllegalStateException("无法打开所选文件")
                                input.use { ins ->
                                    FileOutputStream(cachePath).use { os -> DataUtils.copyStream(ins, os) }
                                }
                                extraApkPath = cachePath
                            } catch (t: Throwable) {
                                File(cachePath).delete()
                                extraApkPath = null
                                noticeMessage = context.getString(
                                    R.string.patch_fetch_prebuilt_signature_failed_format,
                                    t.message ?: t.toString()
                                )
                            }
                        }
                    } else {
                        extraApkPath = null
                    }
                },
                onDismiss = { showPrebuiltPicker = false }
            )
        }

        val choices = moduleChoices
        if (choices != null) {
            FpaSheet(
                title = context.getString(R.string.patch_embed_modules_pick_title),
                onClose = { moduleChoices = null }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = spacing.horizontal, vertical = 6.dp)
                ) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            choices.forEach { choice ->
                                val pkg = choice.info.packageName
                                val checked = pickedModules.contains(pkg)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (checked) pickedModules.remove(pkg) else pickedModules.add(pkg)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = choice.label,
                                            style = MiuixTheme.textStyles.subtitle,
                                            color = colors.onSurface
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "$pkg · ${choice.version}",
                                            style = MiuixTheme.textStyles.footnote2,
                                            color = colors.onSurfaceVariantSummary
                                        )
                                    }
                                    if (checked) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_check),
                                            contentDescription = "已选择",
                                            modifier = Modifier.size(20.dp),
                                            tint = accent
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            embedded.clear()
                            for (choice in choices) {
                                if (pickedModules.contains(choice.info.packageName)) {
                                    embedded.add(
                                        PatchConfig.EmbeddedModule(
                                            choice.info.packageName,
                                            choice.info.apkPath,
                                            choice.info.getDefaultUseApiLevel()
                                        )
                                    )
                                }
                            }
                            moduleChoices = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = "确定", style = MiuixTheme.textStyles.button)
                    }
                }
            }
        }

        if (installConflict) {
            val pc = activeConfig
            FpaMessageDialog(
                title = context.getString(R.string.dialog_hint_title),
                message = context.getString(R.string.patch_install_conflict_message),
                confirmText = context.getString(R.string.patch_uninstall_app),
                dismissText = context.getString(R.string.patch_install_directly),
                onConfirm = {
                    installConflict = false
                    if (pc != null) doUninstall(context, pc) { msg -> noticeMessage = msg }
                },
                onDismiss = {
                    installConflict = false
                    if (pc != null) doInstall(context, pc) { msg -> noticeMessage = msg }
                }
            )
        }

        if (showExitConfirm) {
            FpaMessageDialog(
                title = "放弃本次配置？",
                message = "当前 Patch 配置尚未执行，返回后需要重新选择应用。",
                confirmText = "继续配置",
                dismissText = "放弃并返回",
                onConfirm = { showExitConfirm = false },
                onDismiss = {
                    showExitConfirm = false
                    onBack()
                }
            )
        }

        if (showSignatureMissing) {
            FpaMessageDialog(
                title = context.getString(R.string.patch_signature_missing_title),
                message = context.getString(R.string.patch_signature_missing_message),
                confirmText = context.getString(R.string.patch_signature_missing_action),
                dismissText = context.getString(R.string.patch_signature_missing_retry),
                onConfirm = {
                    showSignatureMissing = false
                    context.startActivity(
                        android.content.Intent(context, SignatureActivity::class.java)
                    )
                },
                onDismiss = {
                    showSignatureMissing = false
                    signConfigs = SignatureProvider.getSignatures()
                    if (signConfigs.isEmpty()) showSignatureMissing = true
                }
            )
        }

        val notice = noticeMessage
        if (notice != null) {
            FpaMessageDialog(
                title = context.getString(R.string.dialog_hint_title),
                message = notice,
                confirmText = context.getString(R.string.dialog_ok),
                onDismiss = { noticeMessage = null }
            )
        }
    }
}

/** 带标题与提示的配置分组卡片。 */
@Composable
private fun SettingsSectionCard(
    title: Int,
    hint: Int,
    content: @Composable () -> Unit
) {
    val colors = MiuixTheme.colorScheme
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = stringRes(title),
                style = MiuixTheme.textStyles.title4,
                color = colors.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringRes(hint),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun stringRes(id: Int): String {
    val context = LocalContext.current
    return context.getString(id)
}

@Composable
private fun ValueRow(label: String, value: String, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.footnote1,
            color = LocalAccentColor.current,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Icon(
            painter = painterResource(R.drawable.icon_chevron_right),
            contentDescription = null,
            modifier = Modifier
                .padding(start = 4.dp)
                .size(18.dp),
            tint = colors.onSurfaceVariantSummary
        )
    }
}

@Composable
private fun StageCard(stage: PatchStage) {
    val colors = MiuixTheme.colorScheme
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val statusLabel = when (stage.status) {
        AppPatchHandler.STAGE_STATUS_RUNNING -> context.getString(R.string.patch_progress_status_running)
        AppPatchHandler.STAGE_STATUS_SUCCESS -> context.getString(R.string.patch_progress_status_success)
        AppPatchHandler.STAGE_STATUS_FAILED -> context.getString(R.string.patch_progress_status_failed)
        else -> context.getString(R.string.patch_progress_status_pending)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stage.title,
                    style = MiuixTheme.textStyles.subtitle,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = statusLabel,
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (stage.status == AppPatchHandler.STAGE_STATUS_FAILED) colors.primary else colors.onSurfaceVariantSummary
                )
            }
            when (stage.status) {
                AppPatchHandler.STAGE_STATUS_RUNNING -> LinearProgressIndicator(modifier = Modifier.width(56.dp))
                AppPatchHandler.STAGE_STATUS_SUCCESS -> Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = accent
                )
                AppPatchHandler.STAGE_STATUS_FAILED -> Text(
                    text = "✕",
                    style = MiuixTheme.textStyles.title4,
                    color = colors.primary
                )
            }
        }
    }
}

private fun clampSignIndex(index: Int, size: Int): Int {
    if (size <= 0) return 0
    if (index < 0) return 0
    return if (index >= size) size - 1 else index
}

private fun hookCoreLabelRes(core: Int): Int = when (core) {
    PatchConfig.HOOK_CORE_PINE -> R.string.patch_hook_core_pine
    PatchConfig.HOOK_CORE_LSPLANT_NOINLINE -> R.string.patch_hook_core_lsplant_noinline
    else -> R.string.patch_hook_core_lsplant
}

private fun engineNameRes(engine: Int): Int = when (engine) {
    PatchConfig.BYPASS_ENGINE_NPATCH -> R.string.patch_bypass_engine_npatch
    PatchConfig.BYPASS_ENGINE_XPATCH -> R.string.patch_bypass_engine_xpatch
    PatchConfig.BYPASS_ENGINE_GOTBINDER -> R.string.patch_bypass_engine_gotbinder
    else -> R.string.patch_bypass_engine_fpa
}

private fun engineHintRes(engine: Int): Int = when (engine) {
    PatchConfig.BYPASS_ENGINE_NPATCH -> R.string.patch_bypass_engine_npatch_hint
    PatchConfig.BYPASS_ENGINE_XPATCH -> R.string.patch_bypass_engine_xpatch_hint
    PatchConfig.BYPASS_ENGINE_GOTBINDER -> R.string.patch_bypass_engine_gotbinder_hint
    else -> R.string.patch_bypass_engine_fpa_hint
}

/** 每个过签引擎可选的档位（type -> 文案资源）。 */
private fun engineLevels(engine: Int): List<Pair<Int, Int>> = when (engine) {
    PatchConfig.BYPASS_ENGINE_NPATCH -> listOf(
        PatchConfig.BYPASS_SIGN_DISABLE to R.string.patch_bypass_none,
        PatchConfig.BYPASS_SIGN_SECCOMP to R.string.patch_bypass_np_basic,
        PatchConfig.BYPASS_SIGN_HOOK to R.string.patch_bypass_np_high,
        PatchConfig.BYPASS_SIGN_MIX to R.string.patch_bypass_np_extreme,
        PatchConfig.BYPASS_SIGN_PLT to R.string.patch_bypass_np_seccomp
    )
    PatchConfig.BYPASS_ENGINE_XPATCH -> listOf(
        PatchConfig.BYPASS_SIGN_SECCOMP to R.string.patch_bypass_seccomp,
        PatchConfig.BYPASS_SIGN_HOOK to R.string.patch_bypass_hook,
        PatchConfig.BYPASS_SIGN_MIX to R.string.patch_bypass_mix,
        PatchConfig.BYPASS_SIGN_PLT to R.string.patch_bypass_plt
    )
    PatchConfig.BYPASS_ENGINE_GOTBINDER -> listOf(
        PatchConfig.BYPASS_SIGN_SECCOMP to R.string.patch_bypass_gb_minimal
    )
    else -> listOf(
        PatchConfig.BYPASS_SIGN_DISABLE to R.string.patch_bypass_none,
        PatchConfig.BYPASS_SIGN_SECCOMP to R.string.patch_bypass_seccomp,
        PatchConfig.BYPASS_SIGN_HOOK to R.string.patch_bypass_hook,
        PatchConfig.BYPASS_SIGN_MIX to R.string.patch_bypass_mix
    )
}

private fun extractProgressMessage(raw: String): String? {
    if (raw.isEmpty()) return null
    val normalized = raw.replace("\r", "")
    for (line in normalized.split("\n")) {
        val message = line.trim()
        if (message.isNotEmpty()) return message
    }
    return null
}

/** 删除 Patch 过程中写入的缓存（与旧版 AppPatchDialog.removeCache 一致）。 */
private fun removePatchCache() {
    val cacheDir = FPAApp.appContext.cacheDir
    FileUtils.delete(cacheDir)
    if (!cacheDir.exists()) cacheDir.mkdirs()
}

private fun ensureInstallSucceeded(result: RemoteInstallResult?, onFailure: (String) -> Unit): Boolean {
    if (result == null) {
        Async.runOnUi { onFailure("Install result is null") }
        return false
    }
    if (!result.success) {
        Async.runOnUi { onFailure(result.getDisplayMessage()) }
        return false
    }
    return true
}

private fun doInstall(context: Context, config: PatchConfig, onFailure: (String) -> Unit) {
    if (ShizukuHelper.hasPermission() && FPAApp.service != null) {
        Async.runLoading(context) { operator ->
            try {
                operator.setText(context.getString(R.string.repo_installing))
                val splits = config.splitApkPaths
                if (splits != null && splits.isNotEmpty()) {
                    val paths = ArrayList<String>()
                    paths.add(config.targetApkPath)
                    paths.addAll(splits)
                    val stage = PMUtils.stageForRemoteInstall(context, paths)
                    try {
                        val result = FPAApp.service.installApks(stage.stagedPaths.toTypedArray())
                        if (!ensureInstallSucceeded(result) { msg -> onFailure(msg) }) return@runLoading
                    } finally {
                        stage.cleanup()
                    }
                    FPAApp.toast(context.getString(R.string.patch_split_install_complete))
                } else {
                    val stage = PMUtils.stageForRemoteInstall(
                        context,
                        java.util.Collections.singletonList(config.targetApkPath)
                    )
                    try {
                        val result = FPAApp.service.installApk(stage.stagedPaths[0])
                        if (!ensureInstallSucceeded(result) { msg -> onFailure(msg) }) return@runLoading
                    } finally {
                        stage.cleanup()
                    }
                    FPAApp.toast(context.getString(R.string.patch_apk_install_complete))
                }
            } catch (t: Throwable) {
                Async.runOnUi { onFailure(t.message ?: t.toString()) }
            }
        }
    } else {
        val splits = config.splitApkPaths
        if (splits != null && splits.isNotEmpty()) {
            PMUtils.installApks(context, config.targetApkPath, splits)
        } else {
            PMUtils.installApk(context, config.targetApkPath)
        }
    }
}

private fun doUninstall(context: Context, config: PatchConfig, onFailure: (String) -> Unit) {
    if (ShizukuHelper.hasPermission() && FPAApp.service != null) {
        Async.runLoading(context) { operator ->
            try {
                operator.setText(context.getString(R.string.patch_uninstalling))
                FPAApp.service.uninstallApk(config.packageName)
                FPAApp.toast(context.getString(R.string.patch_uninstalled))
            } catch (t: Throwable) {
                Async.runOnUi { onFailure(t.message ?: t.toString()) }
            }
        }
    } else {
        PMUtils.uninstallApk(context, config.packageName)
    }
}

private val downloadStampFormat = SimpleDateFormat("yyyyMMddHHmmss", Locale.getDefault())

/** 把 Patch 产物复制到 Download/FPA（split 包打 .apks zip）。 */
private fun copyPatchToDownload(context: Context, config: PatchConfig, onFailure: (String) -> Unit) {
    try {
        Async.runLoading(context) { operator ->
            operator.setText(context.getString(R.string.patch_writing_file))
            val download = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "FPA"
            )
            if (!download.exists() && !download.mkdirs()) {
                throw java.io.IOException("Failed to create download directory")
            }
            val stamp = downloadStampFormat.format(Date(System.currentTimeMillis()))
            val splits = config.splitApkPaths
            if (splits == null || splits.isEmpty()) {
                val fileName = "FPA_Patch_$stamp.apk"
                val targetFile = File(download, fileName)
                try {
                    FileInputStream(config.targetApkPath).use { ins ->
                        FileOutputStream(targetFile).use { fos -> DataUtils.copyStream(ins, fos) }
                    }
                } catch (t: Throwable) {
                    targetFile.delete()
                    throw t
                }
                FPAApp.toast(context.getString(R.string.patch_saved_to_download_format, fileName))
            } else {
                val fileName = "FPA_Patch_$stamp.apks"
                val targetFile = File(download, fileName)
                try {
                    ZipOutputStream(FileOutputStream(targetFile)).use { zOut ->
                        zOut.putNextEntry(ZipEntry("base.apk"))
                        FileInputStream(config.targetApkPath).use { baseIns ->
                            DataUtils.copyStream(baseIns, zOut)
                        }
                        zOut.closeEntry()
                        for (splitPath in splits) {
                            val splitName = File(splitPath).name
                            zOut.putNextEntry(ZipEntry(splitName))
                            FileInputStream(splitPath).use { splitIns ->
                                DataUtils.copyStream(splitIns, zOut)
                            }
                            zOut.closeEntry()
                        }
                    }
                } catch (t: Throwable) {
                    targetFile.delete()
                    throw t
                }
                Async.runOnUi {
                    FPAApp.toast(context.getString(R.string.patch_saved_to_download_format, fileName))
                }
            }
        }
    } catch (t: Throwable) {
        onFailure(context.getString(R.string.patch_save_failed_format, t.toString()))
    }
}
