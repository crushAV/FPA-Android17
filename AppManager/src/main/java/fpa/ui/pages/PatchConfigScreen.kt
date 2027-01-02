package fpa.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.util.Log
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.FPAApp
import `fun`.fpa.R
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.patcher.AppPatchHandler
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.SignConfig
import `fun`.fpa.provider.IAppInfoProvider
import `fun`.fpa.provider.SignatureProvider
import `fun`.fpa.utils.ConfigUtils
import `fun`.fpa.utils.DataUtils
import `fun`.fpa.utils.LastPatchExport
import `fun`.fpa.utils.PMUtils
import `fun`.fpa.utils.SystemFileSelector
import `fun`.fpa.utils.async.Async
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.Writer
import fpa.ui.util.cachedAppIcon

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

    var hookCore by rememberSaveable { mutableStateOf(PatchConfig.normalizeHookCore(config.hook_core)) }
    var engine by rememberSaveable { mutableStateOf(PatchConfig.normalizeBypassEngine(config.bypass_sign_engine)) }
    var bypassType by rememberSaveable {
        mutableStateOf(PatchConfig.coerceBypassType(engine, config.bypass_sign_type))
    }
    var injectFileProvider by rememberSaveable { mutableStateOf(config.inject_file_provider) }
    // 注意：局部状态不要和 PatchConfig 字段同名，否则在 apply 里会被局部变量遮蔽，
    // 导致 standalone / useDynamicLoader 根本没有写进真正的 PatchConfig。
    var dynamicLoaderEnabled by rememberSaveable { mutableStateOf(config.useDynamicLoader) }
    var standaloneMode by rememberSaveable { mutableStateOf(config.standalone) }
    var versionCodeText by rememberSaveable { mutableStateOf(packageInfo.longVersionCode.toString()) }
    var versionCodeError by remember { mutableStateOf<String?>(null) }
    var signConfigs by remember { mutableStateOf<List<SignConfig>>(emptyList()) }
    var signId by rememberSaveable { mutableStateOf(ConfigUtils.readString("useSignConfigId", "") ?: "") }
    var signIndex by rememberSaveable { mutableStateOf(0) }
    var extraApkPath by remember { mutableStateOf(config.extra_app_apk_path) }
    val embedded = rememberSaveable(
        saver = listSaver<SnapshotStateList<PatchConfig.EmbeddedModule>, String>(
            save = { list ->
                list.flatMap { listOf(it.packageName ?: "", it.apkPath ?: "", it.apiLevel.toString()) }
            },
            restore = { flat ->
                mutableStateListOf<PatchConfig.EmbeddedModule>().apply {
                    var i = 0
                    while (i + 2 < flat.size) {
                        val pkg = flat[i]
                        val path = flat[i + 1]
                        val api = flat[i + 2].toIntOrNull() ?: 1
                        if (pkg.isNotEmpty() && path.isNotEmpty()) {
                            add(PatchConfig.EmbeddedModule(pkg, path, api))
                        }
                        i += 3
                    }
                }
            }
        )
    ) {
        mutableStateListOf<PatchConfig.EmbeddedModule>().apply { addAll(config.embeddedModules) }
    }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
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
        val loadedSigns = withContext(Dispatchers.IO) { SignatureProvider.getSignatures() }
        signConfigs = loadedSigns
        signIndex = resolveSignIndex(signConfigs, signId, ConfigUtils.readInt("useSignConfig", 0))
        val chosen = signConfigs.getOrNull(signIndex)
        if (chosen != null && chosen.p_custom_id != signId) {
            signId = chosen.p_custom_id
            ConfigUtils.writeString("useSignConfigId", signId)
            ConfigUtils.writeInt("useSignConfig", signIndex)
        }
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

    val patchScope = rememberCoroutineScope()

    fun runPatch(pc: PatchConfig) {
        val subtitle = context.getString(R.string.patch_progress_dialog_subtitle)
        patchScope.launch {
            var ok = false
            try {
                ok = withContext(Dispatchers.IO) {
                    val writer = object : Writer() {
                        override fun write(cbuf: CharArray, off: Int, len: Int) {
                            val message = extractProgressMessage(String(cbuf, off, len))
                            if (message != null) {
                                patchScope.launch(Dispatchers.Main.immediate) {
                                    if (!patchTerminal) patchMessage = message
                                }
                            }
                        }

                        override fun flush() {}
                        override fun close() {}
                    }
                    val listener = AppPatchHandler.PatchProgressListener { stage, status, detail ->
                        patchScope.launch(Dispatchers.Main.immediate) {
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
                    var patchSucceeded = false
                    try {
                        patchSucceeded = handler.startPatch()
                        if (patchSucceeded) {
                            try {
                                LastPatchExport.save(context.applicationContext, pc)
                            } catch (t: Throwable) {
                                Log.w("PatchConfig", "save last patch failed", t)
                            }
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        Log.e("PatchConfig", "patch crashed", t)
                        patchSucceeded = false
                    } finally {
                        handler.cleanupExtractedSource()
                    }
                    patchSucceeded
                }
            } catch (c: CancellationException) {
                patchRunning = false
                patchDone = true
                patchTerminal = true
                patchOk = false
                showProgress = false
                throw c
            } catch (t: Throwable) {
                Log.e("PatchConfig", "patch coroutine failed", t)
                ok = false
            }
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
    }

    fun beginPatch() {
        if (patchRunning) return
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
            bypass_sign_enhance_mode = PatchConfig.normalizeBypassEnhanceMode(config.bypass_sign_enhance_mode)
            inject_file_provider = injectFileProvider
            useDynamicLoader = dynamicLoaderEnabled
            standalone = standaloneMode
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
        activeConfig?.let { removePatchCache(it) }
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
            operator.setText(context.getString(R.string.patch_embed_modules_scanning))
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
                                    version = "${appInfo2?.versionName ?: ""} (${appInfo2?.versionCode ?: 0})",
                                    recommended = info.isRecommendedFor(packageInfo.packageName),
                                    icon = try {
                                        cachedAppIcon("${info.packageName}#${appInfo2?.versionCode ?: 0}") {
                                            provider.getAppIconByPackageName(info.packageName)
                                        }
                                    } catch (t: Throwable) {
                                        null
                                    }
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
                    moduleChoices = result.sortedWith(
                        compareByDescending<ModuleChoice> { it.recommended }
                            .thenBy { it.label.lowercase() }
                    )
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
            },
            backEnabled = !showProgress && !showSignPicker && !showPrebuiltPicker &&
                moduleChoices == null && !installConflict,
            interceptBack = true
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(horizontal = spacing.horizontal)
            ) {
                if (appInfo.targetSdkVersion >= 37) {
                    Text(
                        text = context.getString(
                            R.string.patch_android17_large_screen_warning,
                            appInfo.targetSdkVersion
                        ),
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    )
                }

                // Hook 核心（保持 5.6 的卡片布局；内部选项使用可拖动的液态玻璃分段选择）
                HookCoreSection(
                    hookCore = hookCore,
                    onHookCoreChange = { hookCore = it }
                )

                Spacer(Modifier.height(spacing.listGap))

                // 过签方案（保持 5.6 的卡片布局；内部引擎与档位使用液态玻璃分段选择）
                BypassSection(
                    engine = engine,
                    bypassType = bypassType,
                    onEngineChange = { newEngine ->
                        engine = newEngine
                        bypassType = PatchConfig.coerceBypassType(newEngine, bypassType)
                        ConfigUtils.writeInt("bypassSignEngine", newEngine)
                    },
                    onBypassTypeChange = { bypassType = it }
                )

                Spacer(Modifier.height(spacing.listGap))

                // 签名与打包
                SigningSection(
                    selectedSignName = selectedSignName,
                    extraApkPath = extraApkPath,
                    versionCodeText = versionCodeText,
                    versionCodeError = versionCodeError,
                    onVersionCodeChange = {
                        versionCodeText = it
                        versionCodeError = null
                    },
                    onPickSign = { showSignPicker = true },
                    onPickPrebuilt = { showPrebuiltPicker = true }
                )

                Spacer(Modifier.height(spacing.listGap))

                // 高级选项
                AdvancedSection(
                    expanded = advancedExpanded,
                    onToggle = { advancedExpanded = !advancedExpanded },
                    useDynamicLoader = dynamicLoaderEnabled,
                    onUseDynamicLoaderChange = { dynamicLoaderEnabled = it },
                    injectFileProvider = injectFileProvider,
                    onInjectFileProviderChange = { injectFileProvider = it }
                )

                Spacer(Modifier.height(spacing.listGap))

                // 补丁形态
                StandaloneSection(
                    standalone = standaloneMode,
                    onStandaloneChange = { checked ->
                        standaloneMode = checked
                        if (!checked) {
                            embedded.clear()
                            pickedModules.clear()
                        }
                    },
                    embedSummary = embedSummary,
                    embeddedEmpty = embedded.isEmpty(),
                    onScanModules = { scanModules() }
                )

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
                Button(
                    onClick = { beginPatch() },
                    enabled = !patchRunning,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = context.getString(R.string.patch_start_button),
                        style = MiuixTheme.textStyles.button
                    )
                }
            }
        }

        if (showProgress) {
            PatchProgressSheet(
                title = patchTitle,
                message = patchMessage,
                stages = stages,
                done = patchDone,
                ok = patchOk,
                onInstall = { requestInstall() },
                onCopyToDownload = {
                    activeConfig?.let { pc -> copyPatchToDownload(context, pc) { msg -> noticeMessage = msg } }
                },
                onClose = { closeProgress() }
            )
        }

        if (showSignPicker) {
            SignPickerSheet(
                signConfigs = signConfigs,
                signIndex = signIndex,
                onPick = { index ->
                    signIndex = index
                    signId = signConfigs.getOrNull(index)?.p_custom_id ?: ""
                    ConfigUtils.writeString("useSignConfigId", signId)
                    ConfigUtils.writeInt("useSignConfig", index)
                    showSignPicker = false
                },
                onClose = { showSignPicker = false }
            )
        }

        if (showPrebuiltPicker) {
            FpaActionListDialog(
                title = context.getString(R.string.patch_prebuilt_apk_action_title),
                options = listOf(
                    context.getString(R.string.patch_prebuilt_choose_apk),
                    context.getString(R.string.patch_prebuilt_disable)
                ),
                onSelect = { which ->
                    if (which == 0) {
                        SystemFileSelector.selectFiles(
                            context.getString(R.string.patch_select_apk_for_signature),
                            "application/vnd.android.package-archive"
                        ) { file ->
                            patchScope.launch {
                                val cachePath = context.cacheDir.absolutePath + "/sign_temp.apk"
                                try {
                                    withContext(Dispatchers.IO) {
                                        val input = context.contentResolver.openInputStream(file.uri)
                                        if (input == null) {
                                            throw IllegalStateException(
                                                context.getString(R.string.common_file_open_failed)
                                            )
                                        }
                                        input.use { ins ->
                                            FileOutputStream(cachePath).use { os ->
                                                DataUtils.copyStream(ins, os)
                                            }
                                        }
                                    }
                                    extraApkPath = cachePath
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (t: Throwable) {
                                    File(cachePath).delete()
                                    extraApkPath = null
                                    noticeMessage = context.getString(
                                        R.string.patch_fetch_prebuilt_signature_failed_format,
                                        t.message ?: t.toString()
                                    )
                                }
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
            EmbedModulesSheet(
                choices = choices,
                initialPicked = pickedModules.toSet(),
                onConfirm = { picked ->
                    embedded.clear()
                    for (choice in choices) {
                        if (picked.contains(choice.info.packageName)) {
                            embedded.add(
                                PatchConfig.EmbeddedModule(
                                    choice.info.packageName,
                                    choice.info.apkPath,
                                    choice.info.getDefaultUseApiLevel()
                                )
                            )
                        }
                    }
                    pickedModules.clear()
                    pickedModules.addAll(picked)
                    moduleChoices = null
                },
                onClose = { moduleChoices = null }
            )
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
                },
                onCancel = { installConflict = false }
            )
        }

        if (showExitConfirm) {
            FpaMessageDialog(
                title = context.getString(R.string.patch_exit_confirm_title),
                message = context.getString(R.string.patch_exit_confirm_message),
                confirmText = context.getString(R.string.patch_exit_continue),
                dismissText = context.getString(R.string.patch_exit_discard),
                onConfirm = { showExitConfirm = false },
                onDismiss = {
                    showExitConfirm = false
                    onBack()
                },
                onCancel = { showExitConfirm = false }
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
                    patchScope.launch {
                        val loadedSigns = withContext(Dispatchers.IO) { SignatureProvider.getSignatures() }
                        signConfigs = loadedSigns
                        signIndex = resolveSignIndex(signConfigs, signId, signIndex)
                        if (signConfigs.isEmpty()) showSignatureMissing = true
                    }
                },
                onCancel = { showSignatureMissing = false }
            )
        }

        val notice = noticeMessage
        if (notice != null) {
            FpaMessageDialog(
                title = context.getString(R.string.dialog_hint_title),
                message = notice,
                confirmText = context.getString(R.string.dialog_ok),
                onConfirm = { noticeMessage = null },
                onDismiss = { noticeMessage = null }
            )
        }
    }
}
