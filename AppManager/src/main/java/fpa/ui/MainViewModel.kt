package fpa.ui

import android.app.Application
import android.os.Environment
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fpa.ui.theme.ThemePreferences
import fpa.ui.theme.ThemeSettings
import fpa.ui.util.cachedAppIcon
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.provider.IAppInfoProvider
import `fun`.fpa.scope.DaemonServiceController
import `fun`.fpa.scope.ModuleScopeProvider
import `fun`.fpa.utils.UserUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 首页与外观设置的状态持有者。
 *
 * 业务状态（已 Patch 应用列表、系统权限状态、搜索词、主题设置）全部收口到 StateFlow，
 * Activity 只负责生命周期/系统回调与启动二级页，不再直接持有 MainUiState 或 SharedPreferences 读取逻辑。
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    private val themePreferences = ThemePreferences(application)
    private val _themeSettings = MutableStateFlow(themePreferences.load())
    val themeSettings: StateFlow<ThemeSettings> = _themeSettings.asStateFlow()

    /** 防止首次加载与用户下拉刷新并发执行，与旧实现保持一致。 */
    private val reloadingApps = AtomicBoolean(false)

    fun setQuery(query: String) {
        _state.update { current ->
            if (current.query == query) current else current.copy(query = query)
        }
    }

    fun updateTheme(settings: ThemeSettings) {
        _themeSettings.value = settings
        themePreferences.save(settings)
    }

    /** 刷新所有文件权限、Shizuku 与服务连接状态。 */
    fun refreshSystemState() {
        val allFilesGranted = Environment.isExternalStorageManager()
        val shizukuEnabled = ShizukuHelper.isEnabled()
        val shizukuGranted = ShizukuHelper.hasPermission()
        val shizukuConnected = DaemonServiceController.isConnected()
        val userManageAvailable = shouldShowUserManage()
        _state.update { current ->
            current.copy(
                allFilesGranted = allFilesGranted,
                shizukuEnabled = shizukuEnabled,
                shizukuGranted = shizukuGranted,
                shizukuConnected = shizukuConnected,
                userManageAvailable = userManageAvailable
            )
        }
    }

    fun shouldShowUserManage(): Boolean {
        return UserUtils.getSelfUserId() == 0 &&
            ShizukuHelper.isEnabled() &&
            ShizukuHelper.hasPermission() &&
            DaemonServiceController.isConnected()
    }

    /**
     * 在 viewModelScope + Dispatchers.IO 上重新扫描已 Patch 应用列表，
     * 结果通过不可变 MainUiState 快照回填；Activity 重建时仍由 ViewModel 保留最近一次结果。
     */
    fun reloadPatchedAppList(userInitiated: Boolean = false) {
        if (!reloadingApps.compareAndSet(false, true)) return
        _state.update { current ->
            if (userInitiated) current.copy(refreshing = true) else current.copy(loading = true)
        }
        viewModelScope.launch {
            try {
                val appContext = getApplication<Application>()
                val items = withContext(Dispatchers.IO) {
                    val result = ArrayList<PatchedAppItem>()
                    val provider = IAppInfoProvider.checkAndGetProvider(appContext)
                    val infos = provider.queryAllAppInfo()
                    for (appInfo in infos) {
                        val patchInfo = AppHelper.checkApkIsPatched(appInfo.apkPath) ?: continue
                        ModuleScopeProvider.syncScopeToFile(appInfo.packageName)
                        val iconKey = "${appInfo.packageName}#${appInfo.versionCode}"
                        val icon = cachedAppIcon(iconKey) {
                            provider.getAppIconByPackageName(appInfo.packageName)
                        }
                        result.add(
                            PatchedAppItem(
                                packageName = appInfo.packageName,
                                appName = appInfo.name ?: appInfo.packageName,
                                versionName = appInfo.versionName ?: "",
                                versionCode = appInfo.versionCode,
                                patchVersionCode = patchInfo.vercode,
                                coreLabel = hookCoreDesc(patchInfo.core_type, appContext),
                                icon = icon,
                                apkPath = appInfo.apkPath ?: "",
                                splitPath = appInfo.splitPath ?: emptyList()
                            )
                        )
                    }
                    result
                }
                _state.update { current ->
                    current.copy(
                        apps = items,
                        loading = false,
                        refreshing = false,
                        userManageAvailable = shouldShowUserManage()
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w("MainViewModel", "reloadPatchedAppList failed: $t")
                _state.update { current ->
                    current.copy(loading = false, refreshing = false)
                }
            } finally {
                reloadingApps.set(false)
            }
        }
    }

    private fun hookCoreDesc(hookCore: Int, context: Application): String = when (hookCore) {
        `fun`.fpa.patcher.PatchConfig.HOOK_CORE_LSPLANT -> "LSPlant"
        `fun`.fpa.patcher.PatchConfig.HOOK_CORE_PINE -> "Pine"
        `fun`.fpa.patcher.PatchConfig.HOOK_CORE_LSPLANT_NOINLINE -> "LSPlantNoInline"
        else -> context.getString(`fun`.fpa.R.string.common_unknown)
    }
}
