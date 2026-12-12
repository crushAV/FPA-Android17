package `fun`.fpa.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import `fun`.fpa.BuildConfig
import `fun`.fpa.FPAApp
import `fun`.fpa.SignatureEditDialog
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.log.LogViewerActivity
import `fun`.fpa.patcher.AppSelectDialog
import `fun`.fpa.patcher.Patcher_PrePatch
import `fun`.fpa.repo.RepoAct
import `fun`.fpa.scope.ModuleScopeDialog
import `fun`.fpa.ui.model.AppItem
import `fun`.fpa.ui.screen.ActionSheetItem
import `fun`.fpa.ui.screen.AppListScreen
import `fun`.fpa.ui.theme.FpaTheme
import `fun`.fpa.ui.vm.AppListViewModel
import `fun`.fpa.ui.vm.AppListViewModelFactory
import `fun`.fpa.user.UserManagementActivity
import `fun`.fpa.utils.FileUtils
import `fun`.fpa.utils.SystemFileSelector
import `fun`.fpa.utils.async.Async
import java.io.File
import java.io.FileOutputStream

/**
 * 新的 Compose 主页。
 *
 * 状态由 [AppListViewModel] 提供，页面只负责渲染与转发操作；
 * 需要复用旧实现的入口（选择应用、签名、用户管理、模块仓库）继续调用原类。
 */
class MainComposeActivity : ComponentActivity() {

    private val viewModel: AppListViewModel by viewModels {
        AppListViewModelFactory(FpaApplication.of(this@MainComposeActivity).container.appRepository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FpaTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                var opsTarget by remember { mutableStateOf<AppItem?>(null) }
                var aboutOpen by remember { mutableStateOf(false) }

                AppListScreen(
                    state = state,
                    versionName = BuildConfig.VERSION_NAME,
                    onRefresh = viewModel::refresh,
                    onQueryChange = viewModel::onQueryChange,
                    onAppClick = { item ->
                        if (item.patchVersionCode < 36) {
                            Toast.makeText(this, "该应用补丁版本过旧，请重新 Patch 后再设置作用域", Toast.LENGTH_SHORT).show()
                        } else {
                            ModuleScopeDialog.show(this, item.packageName)
                        }
                    },
                    onAppLongClick = { opsTarget = it },
                    onAddInstalled = { AppSelectDialog.createAppSelectDialog(this) },
                    onAddApkFile = ::pickApkFile,
                    onOpenRepo = { startActivity(Intent(this, RepoAct::class.java)) },
                    onOpenUsers = { startActivity(Intent(this, UserManagementActivity::class.java)) },
                    onOpenSignatures = { SignatureEditDialog.createDialog(this) },
                    onOpenAbout = { aboutOpen = true },
                )

                opsTarget?.let { item ->
                    AppOperationsSheet(
                        item = item,
                        onDismiss = { opsTarget = null },
                        onDexOpt = {
                            opsTarget = null
                            dexOpt(item)
                        },
                        onOpenLog = {
                            opsTarget = null
                            startActivity(LogViewerActivity.createIntent(this, item.packageName, item.name))
                        },
                        onRepatch = {
                            opsTarget = null
                            Patcher_PrePatch.doProcess(this, item.apkPath, item.splitPath, true)
                        },
                    )
                }

                if (aboutOpen) {
                    AboutDialog(onDismiss = { aboutOpen = false })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 从 Patch 流程或作用域设置返回时，列表可能已经变化
        viewModel.refresh()
    }

    /** 选择本地 APK 后复制到缓存目录，再交给预处理流程。 */
    private fun pickApkFile() {
        SystemFileSelector.selectFiles(
            getString(`fun`.fpa.R.string.main_select_apk_file_title),
            "*/*",
        ) { file -> handleSelectedApk(file) }
    }

    /** 复制选中的 APK 到私有缓存并进入 Patch 配置页。 */
    private fun handleSelectedApk(file: androidx.documentfile.provider.DocumentFile) {
        try {
            val cachePath = cacheDir.absolutePath + "/cached_.apk"
            FileUtils.delete(File(cachePath))
            val input = contentResolver.openInputStream(file.uri)
                ?: throw IllegalStateException("无法读取所选文件")
            input.use { source ->
                FileOutputStream(cachePath).use { target ->
                    source.copyTo(target)
                }
            }
            Patcher_PrePatch.doProcess(this, cachePath, null, false)
        } catch (throwable: Throwable) {
            Toast.makeText(this, "读取 APK 失败：${throwable.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /** 通过 Shizuku 用户服务触发一次 dexopt。 */
    private fun dexOpt(item: AppItem) {
        if (!ShizukuHelper.hasPermission() || FPAApp.service == null) {
            Toast.makeText(this, `fun`.fpa.R.string.shizuku_disabled, Toast.LENGTH_SHORT).show()
            return
        }
        Async.runLoading(this) { operator ->
            operator.setText(getString(`fun`.fpa.R.string.main_dexopt_running))
            FPAApp.service.doDexOpt(item.packageName)
            runOnUiThread {
                Toast.makeText(this, getString(`fun`.fpa.R.string.main_dexopt_complete), Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppOperationsSheet(
    item: AppItem,
    onDismiss: () -> Unit,
    onDexOpt: () -> Unit,
    onOpenLog: () -> Unit,
    onRepatch: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
            Text(
                item.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Spacer(Modifier.height(12.dp))
            ActionSheetItem(
                icon = Icons.Rounded.Bolt,
                title = "DexOpt 优化",
                subtitle = "需要 Shizuku 权限，可改善首次启动速度",
                onClick = onDexOpt,
            )
            ActionSheetItem(
                icon = Icons.Rounded.Description,
                title = "查看运行日志",
                subtitle = "查看该应用内 FPA 的启动与模块日志",
                onClick = onOpenLog,
            )
            ActionSheetItem(
                icon = Icons.Rounded.Refresh,
                title = "重新 Patch",
                subtitle = "使用当前签名与引擎重新生成补丁包",
                onClick = onRepatch,
            )
        }
    }
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("关于 FPA") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                Text(
                    "免 Root 的 Xposed 框架，支持 FPA / NPatch / XPatch 三套过签引擎，适配 Android 17。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "长按列表项可 DexOpt、查看日志或重新 Patch；点击列表项设置模块作用域。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
