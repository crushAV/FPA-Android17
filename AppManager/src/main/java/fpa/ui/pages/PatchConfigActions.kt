package fpa.ui.pages

import android.content.Context
import android.os.Environment
import `fun`.fpa.FPAApp
import `fun`.fpa.R
import `fun`.fpa.RemoteInstallResult
import `fun`.fpa.helper.ShizukuHelper
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.scope.DaemonServiceController
import `fun`.fpa.utils.DataUtils
import `fun`.fpa.utils.FileUtils
import `fun`.fpa.utils.LastPatchExport
import `fun`.fpa.utils.PMUtils
import `fun`.fpa.utils.async.Async
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 只清理本次 Patch 产生的临时产物（目标 APK、重签名 split 缓存），
 * 保留用户选择的源 APK 缓存、预签名 APK、.apks 解包目录等输入，失败后可原地重试。
 */
internal fun removePatchCache(config: PatchConfig?) {
    val cacheDir = FPAApp.appContext.cacheDir
    fun deleteIfInCache(path: String?) {
        if (path.isNullOrEmpty()) return
        try {
            val cacheCanonical = cacheDir.canonicalFile
            val target = File(path).canonicalFile
            if (target == cacheCanonical) return
            if (target.path.startsWith(cacheCanonical.path + File.separator) && target.exists()) {
                FileUtils.delete(target)
            }
        } catch (_: Throwable) {
        }
    }
    deleteIfInCache(config?.targetApkPath)
    val splitCache = File(cacheDir, "split_cache")
    if (splitCache.exists()) FileUtils.delete(splitCache)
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

/** 安装 Patch 产物：有 Shizuku 权限时走远程安装，否则调起系统安装器。 */
internal fun doInstall(context: Context, config: PatchConfig, onFailure: (String) -> Unit) {
    if (ShizukuHelper.hasPermission() && DaemonServiceController.isConnected()) {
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
                        val result = DaemonServiceController.callWithReconnect<RemoteInstallResult>(10) { svc ->
                            svc.installApks(stage.stagedPaths.toTypedArray())
                        }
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
                        val result = DaemonServiceController.callWithReconnect<RemoteInstallResult>(10) { svc ->
                            svc.installApk(stage.stagedPaths[0])
                        }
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

/** 卸载原 App（签名冲突时使用），同样优先走 Shizuku 远程卸载。 */
internal fun doUninstall(context: Context, config: PatchConfig, onFailure: (String) -> Unit) {
    if (ShizukuHelper.hasPermission() && DaemonServiceController.isConnected()) {
        Async.runLoading(context) { operator ->
            try {
                operator.setText(context.getString(R.string.patch_uninstalling))
                DaemonServiceController.callWithReconnect<Unit>(10) { svc ->
                    svc.uninstallApk(config.packageName)
                }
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

/** 把 Patch 产物导出到已保存的导出目录（未设置时回退应用专属输出目录；split 包打成 .apks zip）。 */
internal fun copyPatchToDownload(
    context: Context,
    config: PatchConfig,
    onFailure: (String) -> Unit
) {
    Async.runLoading(context) { operator ->
        operator.setText(context.getString(R.string.patch_writing_file))
        val appContext = context.applicationContext
        val info = try {
            LastPatchExport.read(appContext) ?: LastPatchExport.save(appContext, config)
        } catch (t: Throwable) {
            null
        }
        if (info == null) {
            Async.runOnUi {
                onFailure(context.getString(R.string.tools_export_summary_empty))
            }
        } else {
            try {
                val result = LastPatchExport.exportToConfigured(appContext, info)
                Async.runOnUi {
                    FPAApp.toast(context.getString(R.string.tools_export_done_path_format, result.path))
                }
            } catch (t: Throwable) {
                Async.runOnUi {
                    onFailure(
                        context.getString(
                            R.string.tools_export_failed_format,
                            t.message ?: t.toString()
                        )
                    )
                }
            }
        }
    }
}
