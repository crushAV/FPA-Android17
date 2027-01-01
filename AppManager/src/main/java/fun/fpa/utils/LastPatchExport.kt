package `fun`.fpa.utils

import android.content.Context
import android.net.Uri
import android.util.Log
import `fun`.fpa.patcher.PatchConfig
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 最近一次成功修补产物的展示与导出元数据。 */
data class LastPatchInfo(
    val packageName: String,
    val appName: String,
    val savedAt: Long,
    val fileName: String,
    val payloadName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val split: Boolean
)

/**
 * 把最近一次成功修补的产物留一份到 filesDir/last_patch：
 * - 不放在 cacheDir，清理缓存不会把它删掉；
 * - 下次成功修补会整体覆盖，清理数据会随 filesDir 一起清除；
 * - 单 APK 直接复制，split 包按 base.apk + split 名称打包成 .apks。
 */
object LastPatchExport {
    private const val TAG = "LastPatchExport"
    private const val DIR_NAME = "last_patch"
    private const val TEMP_DIR_NAME = "last_patch.tmp"
    private const val META_NAME = "meta.json"
    private const val BUFFER_SIZE = 64 * 1024
    private const val MIME_APK = "application/vnd.android.package-archive"
    private const val MIME_APKS = "application/zip"

    private val lock = Any()

    private fun storeDir(context: Context): File = File(context.filesDir, DIR_NAME)

    private fun safeName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_', '.')
        return if (cleaned.isEmpty()) "app" else cleaned.take(48)
    }

    private fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
        }
    }

    private fun resolveAppName(context: Context, config: PatchConfig): String {
        val pm = context.packageManager
        try {
            val info = pm.getApplicationInfo(config.packageName, 0)
            val label = pm.getApplicationLabel(info).toString()
            if (label.isNotBlank()) return label
        } catch (_: Throwable) {
            // 还没安装过补丁包时退回从源 APK 读取
        }
        try {
            val archive = pm.getPackageArchiveInfo(config.sourceApkPath, 0)
            val appInfo = archive?.applicationInfo
            if (appInfo != null) {
                appInfo.sourceDir = config.sourceApkPath
                appInfo.publicSourceDir = config.sourceApkPath
                val label = pm.getApplicationLabel(appInfo).toString()
                if (label.isNotBlank()) return label
            }
        } catch (_: Throwable) {
        }
        return config.packageName.ifBlank { "app" }
    }

    /** 在修补成功返回前调用（IO 线程）：持久化产物与元数据。 */
    fun save(context: Context, config: PatchConfig): LastPatchInfo? {
        val appContext = context.applicationContext
        val sourceBase = File(config.targetApkPath)
        if (!sourceBase.isFile || sourceBase.length() <= 0L) {
            Log.w(TAG, "skip saving last patch: base apk missing")
            return null
        }
        val splits = config.splitApkPaths?.filter { File(it).isFile } ?: emptyList()
        val isSplit = splits.isNotEmpty()
        val appName = resolveAppName(appContext, config)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(Date())
        val extension = if (isSplit) "apks" else "apk"
        val payloadName = "payload.$extension"
        val displayName = "FPA_${safeName(appName)}_$stamp.$extension"
        val tempDir = File(appContext.filesDir, TEMP_DIR_NAME)
        FileUtils.delete(tempDir)
        if (!tempDir.mkdirs() && !tempDir.isDirectory) {
            throw java.io.IOException("Failed to create last-patch temp dir")
        }
        return try {
            val payload = File(tempDir, payloadName)
            if (!isSplit) {
                BufferedInputStream(FileInputStream(sourceBase)).use { input ->
                    BufferedOutputStream(FileOutputStream(payload)).use { output ->
                        copy(input, output)
                    }
                }
            } else {
                BufferedOutputStream(FileOutputStream(payload)).use { fileOut ->
                    ZipOutputStream(fileOut).use { zip ->
                        // APK 本身已压缩，这里只做存储，省掉重复压缩的 CPU
                        zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION)
                        zip.putNextEntry(ZipEntry("base.apk"))
                        BufferedInputStream(FileInputStream(sourceBase)).use { input ->
                            copy(input, zip)
                        }
                        zip.closeEntry()
                        splits.forEach { splitPath ->
                            val splitFile = File(splitPath)
                            zip.putNextEntry(ZipEntry(splitFile.name))
                            BufferedInputStream(FileInputStream(splitFile)).use { input ->
                                copy(input, zip)
                            }
                            zip.closeEntry()
                        }
                    }
                }
            }
            val payloadSize = payload.length()
            val savedAt = System.currentTimeMillis()
            val mimeType = if (isSplit) MIME_APKS else MIME_APK
            val meta = JSONObject()
                .put("packageName", config.packageName)
                .put("appName", appName)
                .put("savedAt", savedAt)
                .put("fileName", displayName)
                .put("payloadName", payloadName)
                .put("mimeType", mimeType)
                .put("sizeBytes", payloadSize)
                .put("split", isSplit)
            File(tempDir, META_NAME).writeText(meta.toString(), Charsets.UTF_8)

            // 只在大文件拷贝完成后短暂加锁替换目录，避免 read() 卡主线程
            synchronized(lock) {
                val targetDir = storeDir(appContext)
                FileUtils.delete(targetDir)
                if (!tempDir.renameTo(targetDir)) {
                    throw java.io.IOException("Failed to move last-patch into place")
                }
            }
            LastPatchInfo(
                packageName = config.packageName,
                appName = appName,
                savedAt = savedAt,
                fileName = displayName,
                payloadName = payloadName,
                mimeType = mimeType,
                sizeBytes = payloadSize,
                split = isSplit
            )
        } catch (t: Throwable) {
            FileUtils.delete(tempDir)
            throw t
        }
    }

    /** 读取最近一次成功修补的产物信息；不存在或文件缺失时返回 null。 */
    fun read(context: Context): LastPatchInfo? {
        synchronized(lock) {
            val dir = storeDir(context.applicationContext)
            val metaFile = File(dir, META_NAME)
            if (!metaFile.isFile) return null
            return try {
                val json = JSONObject(metaFile.readText(Charsets.UTF_8))
                val payloadName = json.optString("payloadName")
                if (payloadName.isBlank() || !File(dir, payloadName).isFile) return null
                val size = File(dir, payloadName).length()
                LastPatchInfo(
                    packageName = json.optString("packageName"),
                    appName = json.optString("appName"),
                    savedAt = json.optLong("savedAt"),
                    fileName = json.optString("fileName"),
                    payloadName = payloadName,
                    mimeType = json.optString("mimeType", MIME_APK),
                    sizeBytes = size,
                    split = json.optBoolean("split", false)
                )
            } catch (t: Throwable) {
                Log.w(TAG, "read last patch meta failed: $t")
                null
            }
        }
    }

    /** 把持久化的产物写入用户通过系统保存框选择的 Uri（IO 线程调用）。 */
    fun exportTo(context: Context, info: LastPatchInfo, uri: Uri): Boolean {
        synchronized(lock) {
            val appContext = context.applicationContext
            val payload = File(storeDir(appContext), info.payloadName)
            if (!payload.isFile) return false
            val resolver = appContext.contentResolver
            val output = try {
                resolver.openOutputStream(uri, "wt")
            } catch (_: Throwable) {
                null
            } ?: resolver.openOutputStream(uri, "w") ?: return false
            return try {
                BufferedOutputStream(output).use { out ->
                    BufferedInputStream(FileInputStream(payload)).use { input ->
                        copy(input, out)
                    }
                    out.flush()
                }
                true
            } catch (t: Throwable) {
                Log.w(TAG, "export failed: $t")
                false
            }
        }
    }
}
