@file:Suppress("DEPRECATION")

package `fun`.fpa

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.Patcher_PrePatch
import `fun`.fpa.provider.IAppInfoProvider
import `fun`.fpa.repo.RepoCache
import `fun`.fpa.scope.DaemonServiceController
import `fun`.fpa.scope.ModuleScopeProvider
import `fun`.fpa.utils.AppDataCleaner
import `fun`.fpa.utils.DataUtils
import `fun`.fpa.utils.FileUtils
import `fun`.fpa.utils.PMUtils
import `fun`.fpa.utils.SigningUtils
import `fun`.fpa.utils.SystemFileSelector
import `fun`.fpa.utils.UserUtils
import `fun`.fpa.utils.async.Async
import fpa.ui.FpaActivity
import fpa.ui.FpaSplashHost
import fpa.ui.MainActions
import fpa.ui.MainScreen
import fpa.ui.MainUiState
import fpa.ui.PatchedAppItem
import fpa.ui.pages.AppPickerActivity
import fpa.ui.pages.FpaLoadingOverlay
import fpa.ui.pages.LogViewerActivity
import fpa.ui.pages.ModuleScopeActivity
import fpa.ui.pages.PatchHistoryActivity
import fpa.ui.pages.RepoAct
import fpa.ui.pages.SignatureActivity
import fpa.ui.pages.UserManagementActivity
import fpa.ui.screens.DebugNoticeDialog
import fpa.ui.screens.PermissionDialog
import fpa.ui.screens.UserServiceDialog
import fpa.ui.theme.FpaTheme
import fpa.ui.theme.ThemePreferences
import fpa.ui.theme.ThemeSettings
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * 应用主页面：基于 Miuix Compose 的应用列表 / 工具 / 外观 / 关于四栏界面，
 * 底部为 AndroidLiquidGlass 的悬浮液态玻璃导航栏。
 */
class MainActivity : FpaActivity() {

    companion object {
        private var onAppListChangedCallback: (() -> Unit)? = null

        /** 通知主页面重新加载已处理应用列表。 */
        @JvmStatic
        fun callOnAppListChanged() {
            val callback = onAppListChangedCallback ?: return
            Handler(Looper.getMainLooper()).post { callback() }
        }
    }

    private val uiState = MainUiState()
    private var themeSettings by mutableStateOf(ThemeSettings())
    private lateinit var themePrefs: ThemePreferences
    private lateinit var actions: MainActions

    private var showPermissionDialog by mutableStateOf(false)
    private var showDebugDialog by mutableStateOf(false)
    private var showVersionDialog by mutableStateOf(false)
    private var versionDialogMessage by mutableStateOf("")

    @Volatile
    private var reloadingApps = false
    private var hadManageStoragePermission = false
    /** 回退到系统卸载界面后，返回本页时刷新列表。 */
    private var pendingUninstallRefresh = false

    override val usePageTransitions: Boolean = false

    private val shizukuListener = object : DaemonServiceController.Listener {
        override fun onServiceStateChanged(connected: Boolean) {
            refreshSystemState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HiddenApiBypass.addHiddenApiExemptions("")
        enableEdgeToEdge()

        themePrefs = ThemePreferences(this)
        themeSettings = themePrefs.load()

        actions = MainActions(
            refresh = { reloadPatchedAppList(userInitiated = true) },
            pickInstalledApp = { startActivity(Intent(this, AppPickerActivity::class.java)) },
            pickApkFile = { pickApkFile() },
            openScope = { item ->
                if (item.patchVersionCode < 36) {
                    toast(getString(R.string.main_scope_requires_core_update))
                } else {
                    startActivity(ModuleScopeActivity.createIntent(this, item.packageName))
                }
            },
            launchApp = { item -> launchPatchedApp(item) },
            forceStopApp = { item -> forceStopApp(item) },
            restartApp = { item -> restartPatchedApp(item) },
            dexOpt = { item -> dexOpt(item) },
            viewLog = { item ->
                startActivity(LogViewerActivity.createIntent(this, item.packageName, item.appName))
            },
            cleanCache = { cleanCache() },
            clearData = { clearAppData() },
            rePatch = { item ->
                Patcher_PrePatch.doProcess(this, item.apkPath, item.splitPath, true)
            },
            uninstallApp = { item -> uninstallPatchedApp(item) },
            openHistory = { startActivity(Intent(this, PatchHistoryActivity::class.java)) },
            openRepo = { startActivity(Intent(this, RepoAct::class.java)) },
            openSignatures = { startActivity(Intent(this, SignatureActivity::class.java)) },
            openUsers = {
                if (shouldShowUserManage()) {
                    startActivity(Intent(this, UserManagementActivity::class.java))
                } else {
                    toast(getString(R.string.user_manage_unavailable))
                }
            },
            openLogsHint = { toast(getString(R.string.main_logs_hint)) },
            onShizukuClick = { onShizukuStatusBadgeClick() },
            onOpenAllFilesSettings = { openAllFilesAccessSettings() },
            openLink = { url -> openLink(url) },
            openQq = { qq -> openQqNumber(qq) },
            updateTheme = { settings ->
                themeSettings = settings
                themePrefs.save(settings)
            }
        )

        DaemonServiceController.addListener(shizukuListener)

        setContent {
            FpaTheme(settings = themeSettings) {
                Box(modifier = Modifier.fillMaxSize()) {
                    MainScreen(state = uiState, themeSettings = themeSettings, actions = actions)
                    FpaLoadingOverlay()

                    if (showPermissionDialog) {
                        PermissionDialog(
                            title = getString(R.string.dialog_hint_title),
                            message = getString(R.string.main_all_files_access_message),
                            confirmText = getString(R.string.main_open_settings),
                            dismissText = getString(android.R.string.cancel),
                            onConfirm = {
                                showPermissionDialog = false
                                openAllFilesAccessSettings()
                            },
                            onDismiss = { showPermissionDialog = false }
                        )
                    }
                    if (showDebugDialog) {
                        DebugNoticeDialog(
                            title = getString(R.string.debug_build_title),
                            message = getString(R.string.debug_build_message),
                            onDismiss = { showDebugDialog = false }
                        )
                    }
                    if (showVersionDialog) {
                        UserServiceDialog(
                            title = getString(R.string.user_service_version_title),
                            message = versionDialogMessage,
                            restartText = getString(R.string.user_service_restart),
                            onRestart = {
                                showVersionDialog = false
                                restartShizukuUserService()
                            },
                            onDismiss = { showVersionDialog = false }
                        )
                    }
                    // 液态玻璃品牌启动页：覆盖在首屏之上，约 700ms 后淡出
                    FpaSplashHost(state = uiState, settings = themeSettings)
                }
            }
        }

        onAppListChangedCallback = { reloadPatchedAppList() }
        hadManageStoragePermission = Environment.isExternalStorageManager()
        reloadPatchedAppList()

        ensureAllFilesAccessPermission()

        if (ShizukuHelper.isEnabled() && ShizukuHelper.hasPermission()) {
            createBindShizukuService()
        } else if (ShizukuHelper.isEnabled()) {
            ShizukuHelper.requestPermission { result ->
                if (result) {
                    createBindShizukuService()
                }
                runOnUiThread { refreshSystemState() }
            }
        }
        refreshSystemState()
        showDebugBuildNotice()
    }

    override fun onResume() {
        super.onResume()
        if (ShizukuHelper.isEnabled() && ShizukuHelper.hasPermission() && !DaemonServiceController.isConnected()) {
            DaemonServiceController.ensureConnected()
        }
        refreshSystemState()
        val hasManageStorage = Environment.isExternalStorageManager()
        if (hasManageStorage && !hadManageStoragePermission) {
            // 刚授予“所有文件访问权限”后重新扫描一次，顺带把已修补应用的模块作用域同步到媒体目录
            reloadPatchedAppList()
        }
        hadManageStoragePermission = hasManageStorage
        if (pendingUninstallRefresh) {
            pendingUninstallRefresh = false
            reloadPatchedAppList()
        }
    }

    override fun onDestroy() {
        DaemonServiceController.removeListener(shizukuListener)
        onAppListChangedCallback = null
        reloadingApps = false
        super.onDestroy()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun refreshSystemState() {
        uiState.allFilesGranted = Environment.isExternalStorageManager()
        uiState.shizukuEnabled = ShizukuHelper.isEnabled()
        uiState.shizukuGranted = ShizukuHelper.hasPermission()
        uiState.shizukuConnected = DaemonServiceController.isConnected()
        uiState.userManageAvailable = shouldShowUserManage()
    }

    private fun shouldShowUserManage(): Boolean {
        return UserUtils.getSelfUserId() == 0 &&
            ShizukuHelper.isEnabled() &&
            ShizukuHelper.hasPermission() &&
            DaemonServiceController.isConnected()
    }

    private fun showDebugBuildNotice() {
        if (!BuildConfig.FPA_DEBUG_SIGNING) return
        val expected = BuildConfig.FPA_DEBUG_CERT_SHA256
        if (expected.isNullOrEmpty()) return
        val actual = SigningUtils.getSelfCertSha256(this)
        if (!expected.equals(actual, ignoreCase = true)) return
        showDebugDialog = true
    }

    private fun createBindShizukuService() {
        DaemonServiceController.ensureConnected()
    }

    private fun onShizukuStatusBadgeClick() {
        if (!ShizukuHelper.isEnabled()) {
            toast(getString(R.string.shizuku_disabled))
            return
        }
        if (!ShizukuHelper.hasPermission()) {
            ShizukuHelper.requestPermission { granted ->
                if (granted) {
                    createBindShizukuService()
                }
                runOnUiThread { refreshSystemState() }
            }
            return
        }
        if (!DaemonServiceController.isConnected()) {
            createBindShizukuService()
        }
        showUserServiceVersionDialog()
    }

    private fun showUserServiceVersionDialog() {
        var remoteNonce: String? = null
        try {
            val svc = DaemonServiceController.getCachedRemoteService()
            if (svc != null) {
                remoteNonce = svc.buildNonce
            }
        } catch (t: Throwable) {
            Log.w("MainActivity", "getBuildNonce", t)
        }

        val remoteDisplay = remoteNonce ?: getString(R.string.user_service_remote_nonce_unknown)
        val hint = when {
            remoteNonce == null -> getString(R.string.user_service_nonce_unknown)
            remoteNonce == BuildConfig.BUILD_NONCE -> getString(R.string.user_service_nonce_match)
            else -> getString(R.string.user_service_nonce_mismatch)
        }

        val declaredVersion = DaemonServiceController.getUserServiceVersionCode()
        versionDialogMessage = getString(
            R.string.user_service_version_message,
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,
            BuildConfig.BUILD_NONCE,
            remoteDisplay,
            declaredVersion,
            hint
        )
        showVersionDialog = true
    }

    private fun restartShizukuUserService() {
        DaemonServiceController.restartUserService()
        refreshSystemState()
    }

    private fun ensureAllFilesAccessPermission() {
        if (!Environment.isExternalStorageManager()) {
            showPermissionDialog = true
        }
    }

    private fun openAllFilesAccessSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
        intent.data = Uri.parse("package:$packageName")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            val fallbackIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            fallbackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(fallbackIntent)
        }
    }

    private fun pickApkFile() {
        SystemFileSelector.selectFiles(
            getString(R.string.main_select_apk_file_title),
            "*/*"
        ) { file ->
            try {
                val uri = file?.uri ?: return@selectFiles
                val cachePath = cacheDir.absolutePath + "/cached_.apk"
                val appContext = applicationContext
                // 大 APK 的复制可能持续数秒，放到后台线程避免主线程卡死/ANR。
                Thread({
                    try {
                        FileUtils.delete(File(cachePath))
                        val selected = appContext.contentResolver.openInputStream(uri)
                        if (selected == null) {
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) {
                                    toast(getString(R.string.main_pick_file_failed))
                                }
                            }
                            return@Thread
                        }
                        selected.use { ins ->
                            FileOutputStream(cachePath).use { out ->
                                DataUtils.copyStream(ins, out)
                            }
                        }
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                Patcher_PrePatch.doProcess(this, cachePath, null, false)
                            }
                        }
                    } catch (e: Throwable) {
                        Log.e("SystemFileSelector", Log.getStackTraceString(e))
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                toast(getString(R.string.main_process_apk_failed_format, e.message))
                            }
                        }
                    }
                }, "fpa-pick-apk-copy").start()
            } catch (e: Exception) {
                Log.e("SystemFileSelector", Log.getStackTraceString(e))
                toast(getString(R.string.main_process_apk_failed_format, e.message))
            }
        }
    }

    private fun dexOpt(item: PatchedAppItem) {
        if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
            toast(getString(R.string.shizuku_disabled))
            return
        }
        Async.runLoading(this) { operator ->
            operator.setText(getString(R.string.main_dexopt_running))
            try {
                DaemonServiceController.callWithReconnect<String>(10) { service ->
                    service.doDexOpt(item.packageName)
                }
                runOnUiThread {
                    Toast.makeText(this, getString(R.string.main_dexopt_complete), Toast.LENGTH_SHORT).show()
                }
            } catch (t: Throwable) {
                Log.e("FPA_DEXOPT", "dexOpt failed", t)
                val message = friendlyShizukuError(t)
                runOnUiThread { toast(getString(R.string.main_dexopt_failed_format, message)) }
            }
        }
    }

    private fun launchPatchedApp(item: PatchedAppItem) {
        val intent = packageManager.getLaunchIntentForPackage(item.packageName)
        if (intent == null) {
            toast(getString(R.string.apps_launch_no_launcher))
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            Log.w("MainActivity", "launch app failed", t)
            toast(getString(R.string.apps_launch_failed_format, t.message ?: t.toString()))
        }
    }

    private fun forceStopApp(item: PatchedAppItem) {
        if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
            toast(getString(R.string.shizuku_disabled))
            return
        }
        Async.runLoading(this) { operator ->
            operator.setText(getString(R.string.apps_op_force_stop_running))
            try {
                DaemonServiceController.callWithReconnect<Unit>(10) { service ->
                    service.forceStopPackage(item.packageName)
                }
                runOnUiThread { toast(getString(R.string.apps_op_force_stop_done, item.appName)) }
            } catch (t: Throwable) {
                Log.e("FPA_STOP", "forceStop failed", t)
                val message = friendlyShizukuError(t)
                runOnUiThread { toast(getString(R.string.apps_op_failed_format, message)) }
            }
        }
    }

    private fun restartPatchedApp(item: PatchedAppItem) {
        val intent = packageManager.getLaunchIntentForPackage(item.packageName)
        if (intent == null) {
            toast(getString(R.string.apps_launch_no_launcher))
            return
        }
        if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
            toast(getString(R.string.shizuku_disabled))
            return
        }
        Async.runLoading(this) { operator ->
            operator.setText(getString(R.string.apps_op_restart_running))
            try {
                DaemonServiceController.callWithReconnect<Unit>(10) { service ->
                    service.forceStopPackage(item.packageName)
                }
                runOnUiThread {
                    try {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        startActivity(intent)
                        toast(getString(R.string.apps_op_restart_done, item.appName))
                    } catch (t: Throwable) {
                        Log.w("MainActivity", "relaunch app failed", t)
                        toast(getString(R.string.apps_launch_failed_format, t.message ?: t.toString()))
                    }
                }
            } catch (t: Throwable) {
                Log.e("FPA_RESTART", "restart failed", t)
                val message = friendlyShizukuError(t)
                runOnUiThread { toast(getString(R.string.apps_op_failed_format, message)) }
            }
        }
    }

    private fun uninstallPatchedApp(item: PatchedAppItem) {
        if (ShizukuHelper.isEnabled() && ShizukuHelper.hasPermission()) {
            Async.runLoading(this) { operator ->
                operator.setText(getString(R.string.apps_op_uninstall_running))
                try {
                    DaemonServiceController.callWithReconnect<Unit>(10) { service ->
                        service.uninstallApk(item.packageName)
                    }
                    runOnUiThread {
                        toast(getString(R.string.apps_uninstall_done_format, item.appName))
                        reloadPatchedAppList()
                    }
                } catch (t: Throwable) {
                    Log.e("FPA_UNINSTALL", "shizuku uninstall failed, fallback to system uninstaller", t)
                    runOnUiThread {
                        if (!fallbackSystemUninstall(item)) {
                            toast(getString(R.string.apps_uninstall_failed_format, friendlyShizukuError(t)))
                        }
                    }
                }
            }
        } else {
            if (!fallbackSystemUninstall(item)) {
                toast(getString(R.string.apps_uninstall_failed_format, getString(R.string.shizuku_disabled)))
            }
        }
    }

    private fun fallbackSystemUninstall(item: PatchedAppItem): Boolean {
        pendingUninstallRefresh = true
        val started = PMUtils.uninstallApk(this, item.packageName)
        if (!started) {
            pendingUninstallRefresh = false
        }
        return started
    }

    private fun friendlyShizukuError(t: Throwable): String {
        val raw = t.message ?: t.toString()
        return if (raw.contains("unavailable", ignoreCase = true) || t is android.os.DeadObjectException) {
            getString(R.string.shizuku_connect_failed)
        } else {
            raw
        }
    }

    private fun cleanCache() {
        val appContext = applicationContext
        Async.runCommon("fpa-clean-cache", {
            try {
                val freed = AppDataCleaner.clearCache(appContext)
                runOnUiThread {
                    if (freed > 0L) {
                        toast(getString(R.string.tools_clean_cache_done_format, android.text.format.Formatter.formatShortFileSize(this, freed)))
                    } else {
                        toast(getString(R.string.tools_clean_cache_empty))
                    }
                }
            } catch (t: Throwable) {
                runOnUiThread { toast(getString(R.string.tools_clean_cache_failed_format, t.message ?: t.toString())) }
            }
        })
    }

    private fun clearAppData() {
        val appContext = applicationContext
        Async.runCommon("fpa-clear-data", {
            try {
                AppDataCleaner.clearData(appContext)
                RepoCache.reset()
                runOnUiThread {
                    Toast.makeText(this, getString(R.string.tools_clear_data_done), Toast.LENGTH_SHORT).show()
                    recreate()
                }
            } catch (t: Throwable) {
                runOnUiThread { toast(getString(R.string.tools_clear_data_failed_format, t.message ?: t.toString())) }
            }
        })
    }

    private fun openLink(url: String) {
        when {
            url.contains("t.me/QToolCI") -> openTelegramChannel()
            url.contains("qq.com") -> openQqGroup()
            else -> {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (e: Exception) {
                    toast(getString(R.string.main_open_link_failed_format, url))
                }
            }
        }
    }

    private fun openTelegramChannel() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?domain=QToolCI")))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/QToolCI")))
            } catch (ignored: Exception) {
                toast(getString(R.string.main_open_link_failed_format, "https://t.me/QToolCI"))
            }
        }
    }

    /** 跳转到指定 QQ 号：优先 QQ 资料卡 / 聊天深链，最后回退到网页。 */
    private fun openQqNumber(qq: String) {
        val candidates = listOf(
            "mqqapi://card/show_pslcard?src_type=internal&version=1&uin=$qq&card_type=person&source=qrcode",
            "mqqwpa://im/chat?chat_type=wpa&version=1&src_type=web&web_src=oicqzone.com&uin=$qq",
            "https://wpa.qq.com/msgrd?v=3&uin=$qq&site=qq&menu=yes"
        )
        for (url in candidates) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                return
            } catch (e: Exception) {
                // 尝试下一个跳转方式
            }
        }
        toast(getString(R.string.join_qq_group_failed))
    }

    private fun openQqGroup() {
        val url = getString(R.string.qq_group_url)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast(getString(R.string.join_qq_group_failed))
        }
    }

    private fun reloadPatchedAppList(userInitiated: Boolean = false) {
        if (reloadingApps || isFinishing || isDestroyed) return
        reloadingApps = true
        if (userInitiated) {
            uiState.refreshing = true
        } else {
            uiState.loading = true
        }

        Thread({
            val items = ArrayList<PatchedAppItem>()
            try {
                val provider = IAppInfoProvider.checkAndGetProvider(applicationContext)
                val infos = provider.queryAllAppInfo()
                for (appInfo in infos) {
                    val patchInfo = AppHelper.checkApkIsPatched(appInfo.apkPath) ?: continue
                    ModuleScopeProvider.syncScopeToFile(appInfo.packageName)
                    val icon = drawableToImageBitmap(provider.getAppIconByPackageName(appInfo.packageName))
                    items.add(
                        PatchedAppItem(
                            packageName = appInfo.packageName,
                            appName = appInfo.name ?: appInfo.packageName,
                            versionName = appInfo.versionName ?: "",
                            versionCode = appInfo.versionCode,
                            patchVersionCode = patchInfo.vercode,
                            coreLabel = hookCoreDesc(patchInfo.core_type),
                            icon = icon,
                            apkPath = appInfo.apkPath ?: "",
                            splitPath = appInfo.splitPath ?: emptyList()
                        )
                    )
                }
            } catch (t: Throwable) {
                Log.w("MainActivity", "reloadPatchedAppList failed: $t")
            } finally {
                runOnUiThread {
                    try {
                        if (!isFinishing && !isDestroyed) {
                            uiState.apps.clear()
                            uiState.apps.addAll(items)
                            uiState.userManageAvailable = shouldShowUserManage()
                        }
                    } finally {
                        uiState.loading = false
                        uiState.refreshing = false
                        reloadingApps = false
                    }
                }
            }
        }, "fpa-app-list").start()
    }

    private fun drawableToImageBitmap(drawable: Drawable?): ImageBitmap? {
        if (drawable == null) return null
        return try {
            val size = 128
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            bitmap.asImageBitmap()
        } catch (t: Throwable) {
            null
        }
    }

    private fun hookCoreDesc(hookCore: Int): String = when (hookCore) {
        PatchConfig.HOOK_CORE_LSPLANT -> "LSPlant"
        PatchConfig.HOOK_CORE_PINE -> "Pine"
        PatchConfig.HOOK_CORE_LSPLANT_NOINLINE -> "LSPlantNoInline"
        else -> getString(R.string.common_unknown)
    }
}
