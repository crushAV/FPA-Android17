package fpa.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import fpa.ui.theme.ThemeSettings

/** 首页展示的一条已 Patch 应用。 */
data class PatchedAppItem(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val patchVersionCode: Long,
    val coreLabel: String,
    val icon: ImageBitmap?,
    val apkPath: String,
    val splitPath: List<String>
)

/** Compose 首页的单一状态源，由 MainActivity 在后台线程填充。 */
class MainUiState {
    val apps = mutableStateListOf<PatchedAppItem>()
    var loading by mutableStateOf(true)
    /** 用户主动下拉刷新时为 true，区别于首次进入的整页加载。 */
    var refreshing by mutableStateOf(false)
    var query by mutableStateOf("")
    var shizukuEnabled by mutableStateOf(false)
    var shizukuGranted by mutableStateOf(false)
    var shizukuConnected by mutableStateOf(false)
    var allFilesGranted by mutableStateOf(true)
    var userManageAvailable by mutableStateOf(false)
}

/** MainScreen 向 Activity 回调的所有动作。 */
class MainActions(
    val refresh: () -> Unit,
    val pickInstalledApp: () -> Unit,
    val pickApkFile: () -> Unit,
    val openScope: (PatchedAppItem) -> Unit,
    /** 立刻启动已修补应用。 */
    val launchApp: (PatchedAppItem) -> Unit,
    /** 通过 Shizuku 立即终止应用进程。 */
    val forceStopApp: (PatchedAppItem) -> Unit,
    /** 通过 Shizuku 停止后重新启动应用。 */
    val restartApp: (PatchedAppItem) -> Unit,
    val dexOpt: (PatchedAppItem) -> Unit,
    val viewLog: (PatchedAppItem) -> Unit,
    val rePatch: (PatchedAppItem) -> Unit,
    /** 卸载已修补应用（优先 Shizuku 静默卸载，失败回退系统卸载确认框）。 */
    val uninstallApp: (PatchedAppItem) -> Unit,
    /** 打开补丁历史页。 */
    val openHistory: () -> Unit,
    val openRepo: () -> Unit,
    val openSignatures: () -> Unit,
    val openUsers: () -> Unit,
    val openLogsHint: () -> Unit,
    /** 清理缓存目录。 */
    val cleanCache: () -> Unit,
    /** 清除本应用的全部本地数据并重新加载。 */
    val clearData: () -> Unit,
    val onShizukuClick: () -> Unit,
    val onOpenAllFilesSettings: () -> Unit,
    val openLink: (String) -> Unit,
    /** 直接跳转到指定 QQ 号的聊天/资料卡，而不是固定 QQ 群。 */
    val openQq: (String) -> Unit,
    val updateTheme: (ThemeSettings) -> Unit
)
