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
import android.os.Environment
import android.util.Log
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import `fun`.fpa.FPAApp
import `fun`.fpa.R
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.patcher.AppPatchHandler
import `fun`.fpa.patch.AdvisorInput
import `fun`.fpa.patch.AdvisorReport
import `fun`.fpa.patch.PatchAdvisor
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.PatchPreset
import `fun`.fpa.patcher.PatchPresetEmbedded
import `fun`.fpa.patcher.PatchPresetStore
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
import java.util.zip.ZipFile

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
    var signConfigs by remember { mutableStateOf(SignatureProvider.getSignatures()) }
    var signId by rememberSaveable { mutableStateOf(ConfigUtils.readString("useSignConfigId", "") ?: "") }
    var signIndex by rememberSaveable {
        mutableStateOf(resolveSignIndex(signConfigs, signId, ConfigUtils.readInt("useSignConfig", 0)))
    }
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
    var showPresetSheet by remember { mutableStateOf(false) }
    var presets by remember { mutableStateOf(PatchPresetStore.list(context)) }
    var defaultPreset by remember { mutableStateOf(PatchPresetStore.defaultPreset(context)) }
    var lastUsedPreset by remember { mutableStateOf(PatchPresetStore.lastUsed(context)) }
    var advisorReport by remember { mutableStateOf<AdvisorReport?>(null) }

    fun reloadPresetState() {
        presets = PatchPresetStore.list(context)
        defaultPreset = PatchPresetStore.defaultPreset(context)
        lastUsedPreset = PatchPresetStore.lastUsed(context)
    }

    fun buildCurrentPreset(name: String, id: String = ""): PatchPreset {
        val embeddedPresets = embedded.map {
            PatchPresetEmbedded(
                packageName = it.packageName ?: "",
                apkPath = it.apkPath ?: "",
                apiLevel = it.apiLevel
            )
        }
        return PatchPreset.sanitize(
            PatchPreset(
                id = id,
                name = name,
                hookCore = hookCore,
                bypassEngine = engine,
                bypassType = bypassType,
                signId = signId,
                signIndex = signIndex,
                injectFileProvider = injectFileProvider,
                useDynamicLoader = dynamicLoaderEnabled,
                standalone = standaloneMode,
                embeddedModules = embeddedPresets
            )
        )
    }

    fun applyPreset(preset: PatchPreset, fromLastUsed: Boolean) {
        val applied = PatchPreset.sanitize(preset)
        hookCore = applied.hookCore
        engine = applied.bypassEngine
        bypassType = PatchConfig.coerceBypassType(applied.bypassEngine, applied.bypassType)
        ConfigUtils.writeInt("bypassSignEngine", applied.bypassEngine)
        injectFileProvider = applied.injectFileProvider
        dynamicLoaderEnabled = applied.useDynamicLoader
        standaloneMode = applied.standalone
        embedded.clear()
        var skippedModules = 0
        if (applied.standalone) {
            for (module in applied.embeddedModules) {
                if (File(module.apkPath).isFile) {
                    embedded.add(PatchConfig.EmbeddedModule(module.packageName, module.apkPath, module.apiLevel))
                } else {
                    skippedModules++
                }
            }
        } else {
            skippedModules += applied.embeddedModules.size
        }
        if (signConfigs.isNotEmpty()) {
            val resolvedIndex = resolveSignIndex(signConfigs, applied.signId, applied.signIndex)
            val chosen = signConfigs.getOrNull(resolvedIndex)
            if (chosen != null) {
                signIndex = resolvedIndex
                signId = chosen.p_custom_id ?: ""
                ConfigUtils.writeString("useSignConfigId", signId)
                ConfigUtils.writeInt("useSignConfig", signIndex)
            }
        }
        PatchPresetStore.markLastUsed(context, buildCurrentPreset(""))
        reloadPresetState()
        val label = applied.name.ifEmpty { context.getString(R.string.patch_preset_last_used_title) }
        val message = when {
            fromLastUsed && skippedModules == 0 -> context.getString(R.string.patch_preset_last_used_applied)
            skippedModules > 0 -> context.getString(R.string.patch_preset_applied_with_skipped_format, label, skippedModules)
            else -> context.getString(R.string.patch_preset_applied_format, label)
        }
        FPAApp.toast(message)
    }

    fun matchesPreset(preset: PatchPreset): Boolean {
        if (PatchConfig.normalizeHookCore(preset.hookCore) != hookCore) return false
        if (PatchConfig.normalizeBypassEngine(preset.bypassEngine) != engine) return false
        if (PatchConfig.coerceBypassType(preset.bypassEngine, preset.bypassType) != bypassType) return false
        if (preset.signId != signId) return false
        if (preset.injectFileProvider != injectFileProvider) return false
        if (preset.useDynamicLoader != dynamicLoaderEnabled) return false
        if (preset.standalone != standaloneMode) return false
        if (!preset.standalone && embedded.isNotEmpty()) return false
        val currentModules = embedded.map { Triple(it.packageName ?: "", it.apkPath ?: "", it.apiLevel) }
        val presetModules = preset.embeddedModules.map { Triple(it.packageName, it.apkPath, it.apiLevel) }
        return currentModules == presetModules
    }

    // 只读体检：不写 APK，不阻塞主线程，配置变化时自动刷新。
    LaunchedEffect(
        config.sourceApkPath,
        hookCore,
        engine,
        bypassType,
        dynamicLoaderEnabled,
        standaloneMode,
        embedded.size,
        signConfigs.isEmpty(),
        resumeTick
    ) {
        val source = config.sourceApkPath
        if (source.isNullOrEmpty()) return@LaunchedEffect
        val report = withContext(Dispatchers.IO) {
            val file = File(source)
            val apkSize = if (file.isFile) file.length() else 0L
            val freeSpace = try {
                context.filesDir.usableSpace
            } catch (t: Throwable) {
                0L
            }
            val alreadyPatched = try {
                ZipFile(source).use { zf ->
                    zf.getEntry("fpa/core.so") != null || zf.getEntry("fpa/source.apk") != null
                }
            } catch (t: Throwable) {
                false
            }
            val exportDirLost = try {
                LastPatchExport.hasStoredTarget(context) && LastPatchExport.savedTarget(context) == null
            } catch (t: Throwable) {
                false
            }
            val shizukuReady = try {
                ShizukuHelper.isEnabled() && ShizukuHelper.hasPermission()
            } catch (t: Throwable) {
                false
            }
            val allFilesGranted = try {
                Environment.isExternalStorageManager()
            } catch (t: Throwable) {
                false
            }
            PatchAdvisor.analyze(
                AdvisorInput(
                    apkSizeBytes = apkSize,
                    freeSpaceBytes = freeSpace,
                    splitCount = config.splitApkPaths?.size ?: 0,
                    alreadyPatched = alreadyPatched,
                    embeddedModuleCount = embedded.size,
                    standalone = standaloneMode,
                    bypassType = bypassType,
                    dynamicLoader = dynamicLoaderEnabled,
                    signMissing = signConfigs.isEmpty(),
                    shizukuReady = shizukuReady,
                    allFilesGranted = allFilesGranted,
                    exportDirLost = exportDirLost
                )
            )
        }
        advisorReport = report
    }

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
        signIndex = resolveSignIndex(signConfigs, signId, signIndex)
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

        try {
            PatchPresetStore.markLastUsed(context, PatchPreset.fromConfig(pc, signId, signIndex, ""))
            lastUsedPreset = PatchPresetStore.lastUsed(context)
        } catch (t: Throwable) {
            Log.w("PatchConfig", "record last used preset failed", t)
        }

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
                                        drawableToImageBitmap(provider.getAppIconByPackageName(app.packageName))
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
                moduleChoices == null && !installConflict && !showPresetSheet
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(horizontal = spacing.horizontal)
            ) {
                val report = advisorReport
                if (report != null) {
                    PatchAdvisorCard(
                        report = report,
                        onApplyRecommended = {
                            hookCore = PatchConfig.HOOK_CORE_LSPLANT
                            engine = PatchConfig.BYPASS_ENGINE_FPA
                            bypassType = PatchConfig.BYPASS_SIGN_SECCOMP
                            ConfigUtils.writeInt("bypassSignEngine", PatchConfig.BYPASS_ENGINE_FPA)
                            FPAApp.toast(context.getString(R.string.patch_advisor_recommended_applied))
                        }
                    )
                    Spacer(Modifier.height(spacing.listGap))
                }

                val matchedPresetName = presets.firstOrNull { matchesPreset(it) }?.name
                SettingsSectionCard(
                    title = R.string.patch_preset_section_title,
                    hint = R.string.patch_preset_section_hint
                ) {
                    ValueRow(
                        label = context.getString(R.string.patch_preset_current_row),
                        value = matchedPresetName ?: context.getString(R.string.patch_preset_current_none),
                        onClick = { showPresetSheet = true }
                    )
                    ValueRow(
                        label = context.getString(R.string.patch_preset_default_row),
                        value = defaultPreset?.name ?: context.getString(R.string.patch_preset_default_none),
                        onClick = {
                            val target = defaultPreset
                            if (target != null) {
                                applyPreset(target, fromLastUsed = false)
                            } else {
                                showPresetSheet = true
                            }
                        }
                    )
                }

                Spacer(Modifier.height(spacing.listGap))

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

        if (showPresetSheet) {
            PatchPresetSheet(
                presets = presets,
                defaultId = defaultPreset?.id,
                lastUsed = lastUsedPreset,
                onSaveCurrent = { name ->
                    try {
                        val saved = PatchPresetStore.save(context, buildCurrentPreset(name))
                        reloadPresetState()
                        FPAApp.toast(context.getString(R.string.patch_preset_saved_format, saved.name))
                    } catch (t: Throwable) {
                        FPAApp.toast(t.message ?: t.toString())
                    }
                },
                onApply = { preset ->
                    applyPreset(preset, fromLastUsed = false)
                    showPresetSheet = false
                },
                onApplyLastUsed = { preset ->
                    applyPreset(preset, fromLastUsed = true)
                    showPresetSheet = false
                },
                onSetDefault = { preset ->
                    if (PatchPresetStore.setDefault(context, preset.id)) {
                        reloadPresetState()
                        FPAApp.toast(context.getString(R.string.patch_preset_default_set_format, preset.name))
                    }
                },
                onDelete = { preset ->
                    if (PatchPresetStore.delete(context, preset.id)) {
                        reloadPresetState()
                        FPAApp.toast(context.getString(R.string.patch_preset_deleted))
                    }
                },
                onRename = { preset, newName ->
                    try {
                        val updated = PatchPresetStore.rename(context, preset.id, newName)
                        if (updated != null) {
                            reloadPresetState()
                            FPAApp.toast(context.getString(R.string.patch_preset_renamed_format, updated.name))
                        }
                    } catch (t: Throwable) {
                        FPAApp.toast(t.message ?: t.toString())
                    }
                },
                onClone = { preset ->
                    try {
                        val existingNames = presets.map { it.name }.toSet()
                        var suffix = context.getString(R.string.patch_preset_clone_suffix)
                        var candidate = PatchPreset.normalizeName(preset.name + suffix)
                        var index = 2
                        while (existingNames.contains(candidate) && index <= 999) {
                            suffix = context.getString(R.string.patch_preset_clone_suffix_index, index)
                            candidate = PatchPreset.normalizeName(preset.name + suffix)
                            index++
                        }
                        val cloned = PatchPresetStore.save(context, preset.copy(id = "", name = candidate))
                        reloadPresetState()
                        FPAApp.toast(context.getString(R.string.patch_preset_cloned_format, cloned.name))
                    } catch (t: Throwable) {
                        FPAApp.toast(t.message ?: t.toString())
                    }
                },
                onClose = { showPresetSheet = false }
            )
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
                            val cachePath = context.cacheDir.absolutePath + "/sign_temp.apk"
                            try {
                                val input = context.contentResolver.openInputStream(file.uri)
                                if (input == null) throw IllegalStateException(context.getString(R.string.common_file_open_failed))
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
                    signConfigs = SignatureProvider.getSignatures()
                    if (signConfigs.isEmpty()) showSignatureMissing = true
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
