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

/** 删除 Patch 过程中写入的缓存（与旧版 AppPatchDialog.removeCache 一致）。 */
internal fun removePatchCache() {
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

/** 把 Patch 产物复制到 Download/FPA（split 包打成 .apks zip）。 */
internal fun copyPatchToDownload(context: Context, config: PatchConfig, onFailure: (String) -> Unit) {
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
