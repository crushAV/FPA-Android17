package `fun`.fpa.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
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

/** XPatch 风格的导出目录（持久化 SAF tree URI）。 */
data class ExportTarget(
    val uri: String,
    val label: String,
    val path: String
)

/** 一次导出结果，path 用于 toast 展示完整保存位置。 */
data class ExportResult(
    val fileName: String,
    val path: String,
    val locationLabel: String,
    val uri: String,
    val size: Long
)

/**
 * 最近一次成功修补产物的持久化与导出：
 * - 产物留在 filesDir/last_patch，清理缓存不删，下次成功修补覆盖，清理数据随 filesDir 清除；
 * - 导出目录参考 XPatch：用户可用系统目录选择器持久化一个 SAF 目录，导出时直接写入该目录；
 *   未设置或权限失效时回退到应用专属输出目录（Android/data/<pkg>/files/输出）。
 */
object LastPatchExport {
    private const val TAG = "LastPatchExport"
    private const val DIR_NAME = "last_patch"
    private const val TEMP_DIR_NAME = "last_patch.tmp"
    private const val BACKUP_DIR_NAME = "last_patch.bak"
    private const val META_NAME = "meta.json"
    private const val BUFFER_SIZE = 64 * 1024
    private const val MIME_APK = "application/vnd.android.package-archive"
    private const val MIME_APKS = "application/zip"

    private const val PREF_NAME = "fpa_export"
    private const val KEY_TREE_URI = "export_tree_uri"
    private const val KEY_TREE_LABEL = "export_tree_label"
    private const val OUTPUT_DIR_NAME = "输出"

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
            if (read == -1) break
            if (read > 0) output.write(buffer, 0, read)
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

            // 只在大文件拷贝完成后短暂加锁替换目录，避免 read() 卡主线程。
            // 先把旧目录改名为备份，再原子移入新目录；任一步失败都能恢复旧产物。
            synchronized(lock) {
                val targetDir = storeDir(appContext)
                val backupDir = File(appContext.filesDir, BACKUP_DIR_NAME)
                FileUtils.delete(backupDir)
                val hadOld = targetDir.exists()
                if (hadOld && !targetDir.renameTo(backupDir)) {
                    throw java.io.IOException("Failed to backup last-patch")
                }
                if (!tempDir.renameTo(targetDir)) {
                    if (hadOld) {
                        backupDir.renameTo(targetDir)
                    }
                    throw java.io.IOException("Failed to move last-patch into place")
                }
                FileUtils.delete(backupDir)
            }
            val info = LastPatchInfo(
                packageName = config.packageName,
                appName = appName,
                savedAt = savedAt,
                fileName = displayName,
                payloadName = payloadName,
                mimeType = mimeType,
                sizeBytes = payloadSize,
                split = isSplit
            )
            try {
                PatchHistoryStore.record(
                    appContext,
                    config,
                    File(storeDir(appContext), payloadName),
                    appName,
                    savedAt,
                    displayName,
                    mimeType,
                    isSplit
                )
            } catch (t: Throwable) {
                Log.w(TAG, "record patch history failed", t)
            }
            info
        } catch (t: Throwable) {
            FileUtils.delete(tempDir)
            throw t
        }
    }

    private fun readFromDir(dir: File): LastPatchInfo? {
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

    /** 读取最近一次成功修补的产物信息；不存在或文件缺失时返回 null。 */
    fun read(context: Context): LastPatchInfo? {
        val appContext = context.applicationContext
        synchronized(lock) {
            val dir = storeDir(appContext)
            val info = readFromDir(dir)
            if (info != null) return info
            // 上次替换目录时若中途崩溃，旧目录会留在备份目录，读时自动恢复。
            val backupDir = File(appContext.filesDir, BACKUP_DIR_NAME)
            val backupInfo = readFromDir(backupDir) ?: return null
            FileUtils.delete(dir)
            if (backupDir.renameTo(dir)) {
                return readFromDir(dir) ?: backupInfo
            }
            try {
                FileUtils.copy(
                    File(backupDir, backupInfo.payloadName).absolutePath,
                    File(dir, backupInfo.payloadName).absolutePath
                )
                FileUtils.copy(
                    File(backupDir, META_NAME).absolutePath,
                    File(dir, META_NAME).absolutePath
                )
            } catch (_: Throwable) {
            }
            return readFromDir(dir) ?: backupInfo
        }
    }

    // ---------------- 导出目录（SAF tree） ----------------

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun storedTargetLabel(context: Context): String =
        prefs(context).getString(KEY_TREE_LABEL, "").orEmpty()

    fun hasStoredTarget(context: Context): Boolean =
        !prefs(context).getString(KEY_TREE_URI, "").orEmpty().isBlank()

    fun hasPersistedAccess(context: Context, treeUri: String): Boolean {
        if (treeUri.isBlank()) return false
        return try {
            context.applicationContext.contentResolver.persistedUriPermissions.any { permission ->
                permission.uri.toString() == treeUri && permission.isReadPermission && permission.isWritePermission
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** 返回仍具权限的已保存导出目录；未设置或权限已失效返回 null。 */
    fun savedTarget(context: Context): ExportTarget? {
        val appContext = context.applicationContext
        val uri = prefs(appContext).getString(KEY_TREE_URI, "").orEmpty()
        if (uri.isBlank() || !hasPersistedAccess(appContext, uri)) return null
        val label = prefs(appContext).getString(KEY_TREE_LABEL, "").orEmpty()
            .ifBlank { queryTreeLabel(appContext, uri) }
            .ifBlank { uri }
        return ExportTarget(uri = uri, label = label, path = pathOfTree(uri))
    }

    /** 保存用户选择的 SAF 目录并持久化读写权限。 */
    fun saveTarget(context: Context, uri: Uri): ExportTarget? {
        val appContext = context.applicationContext
        val treeUri = uri.toString()
        if (treeUri.isBlank()) return null
        val resolver = appContext.contentResolver
        val granted = try {
            resolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            true
        } catch (t: Throwable) {
            Log.w(TAG, "takePersistableUriPermission failed: $t")
            hasPersistedAccess(appContext, treeUri)
        }
        if (!granted) return null
        val previous = prefs(appContext).getString(KEY_TREE_URI, "").orEmpty()
        if (previous.isNotBlank() && previous != treeUri) {
            runCatching {
                resolver.releasePersistableUriPermission(
                    Uri.parse(previous),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        val label = queryTreeLabel(appContext, treeUri).ifBlank { pathOfTree(treeUri) }.ifBlank { treeUri }
        prefs(appContext).edit()
            .putString(KEY_TREE_URI, treeUri)
            .putString(KEY_TREE_LABEL, label)
            .apply()
        return ExportTarget(uri = treeUri, label = label, path = pathOfTree(treeUri))
    }

    /** 清除已保存导出目录，恢复默认输出目录。 */
    fun clearTarget(context: Context) {
        val appContext = context.applicationContext
        val previous = prefs(appContext).getString(KEY_TREE_URI, "").orEmpty()
        if (previous.isNotBlank()) {
            runCatching {
                appContext.contentResolver.releasePersistableUriPermission(
                    Uri.parse(previous),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        prefs(appContext).edit().remove(KEY_TREE_URI).remove(KEY_TREE_LABEL).apply()
    }

    private fun queryTreeLabel(context: Context, treeUri: String): String = try {
        val uri = Uri.parse(treeUri)
        val document = DocumentsContract.buildDocumentUriUsingTree(
            uri,
            DocumentsContract.getTreeDocumentId(uri)
        )
        queryDisplayName(context, document).orEmpty()
    } catch (_: Throwable) {
        ""
    }

    private fun queryDisplayName(context: Context, documentUri: Uri): String? = try {
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        context.contentResolver.query(documentUri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Throwable) {
        null
    }

    private fun pathOfTree(treeUri: String): String = try {
        val uri = Uri.parse(treeUri)
        val documentId = DocumentsContract.getTreeDocumentId(uri)
        val volume = documentId.substringBefore(':')
        val tail = documentId.substringAfter(':', "")
        val root = when (volume) {
            "primary" -> "/storage/emulated/0"
            "home" -> "/storage/emulated/0/Documents"
            "downloads" -> "/storage/emulated/0/Download"
            "raw" -> ""
            else -> if (volume.isBlank()) "" else "/storage/$volume"
        }
        when {
            tail.isBlank() -> root.ifBlank { "/" }
            root.isBlank() -> tail
            else -> "$root/$tail"
        }
    } catch (_: Throwable) {
        ""
    }

    // ---------------- 兼容旧调用的主动保存框导出 ----------------

    /** 写入单个系统保存框 Uri（保留以兼容旧入口）。 */
    fun exportTo(context: Context, info: LastPatchInfo, uri: Uri): Boolean {
        synchronized(lock) {
            val appContext = context.applicationContext
            val payload = File(storeDir(appContext), info.payloadName)
            if (!payload.isFile) return false
            return try {
                val output = appContext.contentResolver.openOutputStream(uri, "wt")
                    ?: appContext.contentResolver.openOutputStream(uri, "w")
                    ?: return false
                BufferedOutputStream(output).use { out ->
                    BufferedInputStream(FileInputStream(payload)).use { input ->
                        copy(input, out)
                    }
                    out.flush()
                }
                true
            } catch (t: Throwable) {
                Log.w(TAG, "exportTo failed: $t")
                false
            }
        }
    }

    // ---------------- XPatch 风格目录导出 ----------------

    private fun defaultOutputDir(context: Context): File {
        // 直接使用系统分配的专属外部目录（Android/data/<pkg>/files/输出），
        // 避免手动拼接 /sdcard 在分区存储设备上不可写。
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, OUTPUT_DIR_NAME)
        if (dir.mkdirs() || dir.isDirectory) return dir
        throw java.io.IOException("Failed to create export directory")
    }

    private fun uniqueLocalFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem($index)$ext")
            index++
        }
        return candidate
    }

    private fun uniqueSafName(context: Context, treeUri: String, desired: String): String {
        return try {
            val uri = Uri.parse(treeUri)
            val treeDoc = DocumentsContract.getTreeDocumentId(uri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, treeDoc)
            val existing = HashSet<String>()
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { existing.add(it) }
                }
            }
            if (!existing.contains(desired)) return desired
            val dot = desired.lastIndexOf('.')
            val stem = if (dot > 0) desired.substring(0, dot) else desired
            val ext = if (dot > 0) desired.substring(dot) else ""
            var index = 1
            var name = desired
            while (existing.contains(name)) {
                name = "$stem($index)$ext"
                index++
            }
            name
        } catch (_: Throwable) {
            desired
        }
    }

    private fun exportToSafTree(
        context: Context,
        payload: File,
        info: LastPatchInfo,
        target: ExportTarget
    ): ExportResult {
        val resolver = context.contentResolver
        val treeUri = Uri.parse(target.uri)
        val parentDocument = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )
        val finalName = uniqueSafName(context, target.uri, info.fileName)
        val documentUri = DocumentsContract.createDocument(
            resolver, parentDocument, info.mimeType, finalName
        ) ?: throw java.io.IOException("Failed to create document")
        var written = 0L
        try {
            val output = resolver.openOutputStream(documentUri, "w")
                ?: throw java.io.IOException("Failed to open output stream")
            BufferedOutputStream(output).use { out ->
                BufferedInputStream(FileInputStream(payload)).use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        written += read
                    }
                }
                out.flush()
            }
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }
            throw t
        }
        if (written <= 0L) {
            runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }
            throw java.io.IOException("Exported file is empty")
        }
        val savedName = queryDisplayName(context, documentUri) ?: finalName
        val location = target.path.ifBlank { target.label }.trimEnd('/')
        return ExportResult(
            fileName = savedName,
            path = if (location.isBlank()) savedName else "$location/$savedName",
            locationLabel = target.label,
            uri = documentUri.toString(),
            size = written
        )
    }

    private fun exportToLocal(context: Context, payload: File, info: LastPatchInfo): ExportResult {
        val dir = defaultOutputDir(context)
        val target = uniqueLocalFile(dir, info.fileName)
        try {
            BufferedInputStream(FileInputStream(payload)).use { input ->
                BufferedOutputStream(FileOutputStream(target)).use { out ->
                    copy(input, out)
                    out.flush()
                }
            }
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
        return ExportResult(
            fileName = target.name,
            path = target.absolutePath,
            locationLabel = dir.absolutePath,
            uri = Uri.fromFile(target).toString(),
            size = target.length()
        )
    }

    /**
     * 导出最近一次修补产物（IO 线程）：
     * 优先写到已保存的 SAF 导出目录；不可用或写入失败时回退到应用专属输出目录。
     */
    fun exportToConfigured(context: Context, info: LastPatchInfo): ExportResult {
        val appContext = context.applicationContext
        synchronized(lock) {
            val payload = File(storeDir(appContext), info.payloadName)
            if (!payload.isFile || payload.length() <= 0L) {
                throw java.io.IOException("Last patch payload missing")
            }
            return exportPayloadLocked(appContext, payload, info)
        }
    }

    /** 导出历史记录里的任意 payload（IO 线程）；逻辑与最近一次导出一致。 */
    fun exportPayloadToConfigured(context: Context, payload: File, info: LastPatchInfo): ExportResult {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (!payload.isFile || payload.length() <= 0L) {
                throw java.io.IOException("Patch history payload missing")
            }
            return exportPayloadLocked(appContext, payload, info)
        }
    }

    private fun exportPayloadLocked(appContext: Context, payload: File, info: LastPatchInfo): ExportResult {
        val saved = savedTarget(appContext)
        if (saved != null) {
            try {
                return exportToSafTree(appContext, payload, info, saved)
            } catch (t: Throwable) {
                Log.w(TAG, "export to saved directory failed, falling back", t)
            }
        }
        return exportToLocal(appContext, payload, info)
    }
}
