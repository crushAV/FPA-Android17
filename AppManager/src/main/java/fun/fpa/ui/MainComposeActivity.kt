package `fun`.fpa.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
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
import `fun`.fpa.ui.screen.ThemeSettingsContent
import `fun`.fpa.ui.theme.FpaTheme
import `fun`.fpa.ui.vm.AppListViewModel
import `fun`.fpa.ui.vm.ThemeViewModel
import `fun`.fpa.user.UserManagementActivity
import `fun`.fpa.utils.FileUtils
import `fun`.fpa.utils.SystemFileSelector
import `fun`.fpa.utils.async.Async
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import java.io.File
import java.io.FileOutputStream

/**
 * Compose 主页。
 *
 * 状态由 [AppListViewModel] 提供、外观设置由 [ThemeViewModel] 提供，两者都由 Hilt 注入；
 * 页面只负责渲染与转发操作。需要复用旧实现的入口（选择应用、签名、用户管理、模块仓库）继续调用原类。
 */
@AndroidEntryPoint
class MainComposeActivity : ComponentActivity() {

    private val viewModel: AppListViewModel by viewModels()
    private val themeViewModel: ThemeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by themeViewModel.settings.collectAsStateWithLifecycle()
            FpaTheme(mode = settings.mode, dynamicColor = settings.dynamicColor) {
                val state by viewModel.state.collectAsStateWithLifecycle()
                var opsTarget by remember { mutableStateOf<AppItem?>(null) }
                var themeOpen by remember { mutableStateOf(false) }
                var aboutOpen by remember { mutableStateOf(false) }

                AppListScreen(
                    state = state,
                    onRefresh = viewModel::refresh,
                    onQueryChange = viewModel::onQueryChange,
                    onAppClick = { item ->
                        if (item.patchVersionCode < 36) {
                            toast("该应用补丁版本过旧，请重新 Patch 后再设置作用域")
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
                    onOpenTheme = { themeOpen = true },
                    onOpenAbout = { aboutOpen = true },
                )

                WindowDialog(
                    title = opsTarget?.name,
                    summary = opsTarget?.packageName,
                    show = opsTarget != null,
                    onDismissRequest = { opsTarget = null },
                ) {
                    val item = opsTarget
                    if (item != null) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Card {
                                Column {
                                    ActionSheetItem(
                                        icon = Icons.Rounded.Bolt,
                                        title = "DexOpt 优化",
                                        subtitle = "需要 Shizuku 权限，可改善首次启动速度",
                                        onClick = {
                                            opsTarget = null
                                            dexOpt(item)
                                        },
                                    )
                                    ActionSheetItem(
                                        icon = Icons.Rounded.Description,
                                        title = "查看运行日志",
                                        subtitle = "查看该应用内 FPA 的启动与模块日志",
                                        onClick = {
                                            opsTarget = null
                                            startActivity(
                                                LogViewerActivity.createIntent(
                                                    this@MainComposeActivity,
                                                    item.packageName,
                                                    item.name,
                                                )
                                            )
                                        },
                                    )
                                    ActionSheetItem(
                                        icon = Icons.Rounded.Refresh,
                                        title = "重新 Patch",
                                        subtitle = "使用当前签名与引擎重新生成补丁包",
                                        onClick = {
                                            opsTarget = null
                                            Patcher_PrePatch.doProcess(this@MainComposeActivity, item.apkPath, item.splitPath, true)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                WindowDialog(
                    title = "外观与主题",
                    show = themeOpen,
                    onDismissRequest = { themeOpen = false },
                ) {
                    ThemeSettingsContent(
                        settings = settings,
                        onModeChange = themeViewModel::setMode,
                        onDynamicColorChange = themeViewModel::setDynamicColor,
                    )
                }

                WindowDialog(
                    title = "关于 FPA",
                    show = aboutOpen,
                    onDismissRequest = { aboutOpen = false },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Card {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                    style = MiuixTheme.textStyles.subtitle,
                                )
                                Text(
                                    text = "免 Root 的 Xposed 框架，支持 FPA / NPatch / XPatch 三套过签引擎，适配 Android 17。",
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 从 Patch 流程或作用域设置返回时，列表可能已经变化
        viewModel.refresh()
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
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
            toast("读取 APK 失败：${throwable.message}")
        }
    }

    /** 通过 Shizuku 用户服务触发一次 dexopt。 */
    private fun dexOpt(item: AppItem) {
        if (!ShizukuHelper.hasPermission() || FPAApp.service == null) {
            toast(getString(`fun`.fpa.R.string.shizuku_disabled))
            return
        }
        Async.runLoading(this) { operator ->
            operator.setText(getString(`fun`.fpa.R.string.main_dexopt_running))
            FPAApp.service.doDexOpt(item.packageName)
            runOnUiThread {
                toast(getString(`fun`.fpa.R.string.main_dexopt_complete))
            }
        }
    }
}