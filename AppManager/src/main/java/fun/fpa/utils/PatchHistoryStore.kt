package `fun`.fpa.utils

import android.content.Context
import android.content.pm.PackageManager
import android.system.Os
import android.util.Log
import `fun`.fpa.patcher.PatchConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** 一次成功修补的历史记录（产物副本与元数据）。 */
data class PatchHistoryRecord(
    val id: String,
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val savedAt: Long,
    val fileName: String,
    val payloadName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val split: Boolean,
    val engine: Int,
    val bypassType: Int,
    val bypassAlias: String,
    val dynamicMode: Boolean,
    val standalone: Boolean
)

/**
 * 补丁历史持久化（参考 XPatch HistoryStore）：
 * - filesDir/patch_history/<id>/ 保存产物副本，index.json 保存元数据；
 * - 与 last_patch 共存：记录时优先硬链接 payload，无法硬链接时退回复制；
 * - 默认最多保留 30 条 / 1 GiB，超出后清理最旧记录及其文件；
 * - 所有文件操作在 IO 线程调用；清理缓存不会删除，清理应用数据随 filesDir 一起清除。
 */
object PatchHistoryStore {
    private const val TAG = "PatchHistoryStore"
    private const val DIR_NAME = "patch_history"
    private const val INDEX_NAME = "index.json"
    private const val MAX_RECORDS = 30
    private const val MAX_TOTAL_BYTES = 1024L * 1024L * 1024L
    private val lock = Any()

    fun storeDir(context: Context): File = File(context.applicationContext.filesDir, DIR_NAME)

    fun recordDir(context: Context, id: String): File = File(storeDir(context), id)

    fun payloadFile(context: Context, record: PatchHistoryRecord): File =
        File(recordDir(context, record.id), record.payloadName)

    fun payloadExists(context: Context, record: PatchHistoryRecord): Boolean =
        payloadFile(context, record).isFile && payloadFile(context, record).length() > 0L

    fun list(context: Context): List<PatchHistoryRecord> = synchronized(lock) {
        readIndex(context).sortedByDescending { it.savedAt }
    }

    fun record(
        context: Context,
        config: PatchConfig,
        sourcePayload: File,
        appName: String,
        savedAt: Long,
        fileName: String,
        mimeType: String,
        split: Boolean
    ): PatchHistoryRecord? {
        if (!sourcePayload.isFile || sourcePayload.length() <= 0L) {
            return null
        }
        val appContext = context.applicationContext
        val payloadName = if (split) "payload.apks" else "payload.apk"
        val safePkg = config.packageName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
        val id = "${savedAt}_$safePkg"
        val dir = recordDir(appContext, id)
        val target = File(dir, payloadName)
        synchronized(lock) {
            try {
                dir.mkdirs()
                if (!dir.isDirectory) return null
                // 优先硬链接，避免同一份 APK 在大文件上占两份空间。
                if (target.exists()) target.delete()
                val linked = runCatching {
                    Os.link(sourcePayload.absolutePath, target.absolutePath)
                }.isSuccess
                if (!linked) {
                    FileInputStream(sourcePayload).use { input ->
                        FileOutputStream(target).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                if (!target.isFile || target.length() <= 0L) {
                    runCatching { target.delete() }
                    return null
                }
                val pkgInfo = readPackageMeta(appContext, config)
                val record = PatchHistoryRecord(
                    id = id,
                    packageName = config.packageName,
                    appName = appName,
                    versionName = pkgInfo.first,
                    versionCode = if (config.real_version_code > 0) config.real_version_code else pkgInfo.second,
                    savedAt = savedAt,
                    fileName = fileName,
                    payloadName = payloadName,
                    mimeType = mimeType,
                    sizeBytes = target.length(),
                    split = split,
                    engine = config.bypass_sign_engine,
                    bypassType = config.bypass_sign_type,
                    bypassAlias = PatchConfig.describeBypassAlias(
                        config.bypass_sign_engine, config.bypass_sign_type
                    ),
                    dynamicMode = config.useDynamicLoader,
                    standalone = config.standalone
                )
                writeMeta(File(dir, "meta.json"), record)
                val records = readIndex(appContext).toMutableList()
                records.removeAll { it.id == record.id }
                records.add(record)
                pruneLocked(appContext, records)
                writeIndex(appContext, records)
                return record
            } catch (t: Throwable) {
                Log.w(TAG, "record history failed", t)
                runCatching { if (target.exists()) target.delete() }
                return null
            }
        }
    }

    fun delete(context: Context, id: String): Boolean = synchronized(lock) {
        val appContext = context.applicationContext
        val records = readIndex(appContext).toMutableList()
        val removed = records.removeAll { it.id == id }
        if (removed) writeIndex(appContext, records)
        runCatching { FileUtils.delete(recordDir(appContext, id)) }
        removed
    }

    /** 删除所有产物文件已丢失的历史记录，返回被清理的记录数。 */
    fun clearMissing(context: Context): Int = synchronized(lock) {
        val appContext = context.applicationContext
        val records = readIndex(appContext).toMutableList()
        val missing = records.filterNot { payloadExists(appContext, it) }
        if (missing.isEmpty()) return 0
        records.removeAll(missing.toSet())
        missing.forEach { runCatching { FileUtils.delete(recordDir(appContext, it.id)) } }
        writeIndex(appContext, records)
        missing.size
    }

    fun clearAll(context: Context): Boolean = synchronized(lock) {
        val appContext = context.applicationContext
        runCatching { FileUtils.delete(storeDir(appContext)) }
        storeDir(appContext).mkdirs()
    }

    private fun pruneLocked(context: Context, records: MutableList<PatchHistoryRecord>) {
        records.sortByDescending { it.savedAt }
        var total = records.sumOf { it.sizeBytes }
        val kept = ArrayList<PatchHistoryRecord>()
        for (record in records) {
            if (kept.size >= MAX_RECORDS || (kept.isNotEmpty() && total > MAX_TOTAL_BYTES)) {
                total -= record.sizeBytes
                runCatching { FileUtils.delete(recordDir(context, record.id)) }
                continue
            }
            kept.add(record)
        }
        records.clear()
        records.addAll(kept)
    }

    private fun readPackageMeta(context: Context, config: PatchConfig): Pair<String, Long> {
        val pm = context.packageManager
        try {
            val installed = pm.getPackageInfo(config.packageName, 0)
            val name = installed.versionName ?: ""
            val code = if (android.os.Build.VERSION.SDK_INT >= 28) installed.longVersionCode else 0L
            if (name.isNotEmpty() || code > 0L) return name to code
        } catch (_: Throwable) {
        }
        try {
            val archive = pm.getPackageArchiveInfo(config.sourceApkPath, PackageManager.GET_META_DATA)
            if (archive != null) {
                val code = if (android.os.Build.VERSION.SDK_INT >= 28) archive.longVersionCode else 0L
                return (archive.versionName ?: "") to code
            }
        } catch (_: Throwable) {
        }
        return "" to 0L
    }

    private fun readIndex(context: Context): MutableList<PatchHistoryRecord> {
        val result = ArrayList<PatchHistoryRecord>()
        val file = File(storeDir(context), INDEX_NAME)
        if (!file.isFile) return result
        try {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                result.add(
                    PatchHistoryRecord(
                        id = id,
                        packageName = o.optString("packageName"),
                        appName = o.optString("appName"),
                        versionName = o.optString("versionName"),
                        versionCode = o.optLong("versionCode"),
                        savedAt = o.optLong("savedAt"),
                        fileName = o.optString("fileName"),
                        payloadName = o.optString("payloadName", "payload.apk"),
                        mimeType = o.optString("mimeType", "application/vnd.android.package-archive"),
                        sizeBytes = o.optLong("sizeBytes"),
                        split = o.optBoolean("split"),
                        engine = o.optInt("engine"),
                        bypassType = o.optInt("bypassType"),
                        bypassAlias = o.optString("bypassAlias"),
                        dynamicMode = o.optBoolean("dynamicMode"),
                        standalone = o.optBoolean("standalone")
                    )
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "read history index failed", t)
        }
        return result
    }

    private fun writeIndex(context: Context, records: List<PatchHistoryRecord>) {
        val array = JSONArray()
        records.sortedByDescending { it.savedAt }.forEach { r ->
            array.put(JSONObject().apply {
                put("id", r.id)
                put("packageName", r.packageName)
                put("appName", r.appName)
                put("versionName", r.versionName)
                put("versionCode", r.versionCode)
                put("savedAt", r.savedAt)
                put("fileName", r.fileName)
                put("payloadName", r.payloadName)
                put("mimeType", r.mimeType)
                put("sizeBytes", r.sizeBytes)
                put("split", r.split)
                put("engine", r.engine)
                put("bypassType", r.bypassType)
                put("bypassAlias", r.bypassAlias)
                put("dynamicMode", r.dynamicMode)
                put("standalone", r.standalone)
            })
        }
        val dir = storeDir(context)
        if (!dir.exists()) dir.mkdirs()
        val tmp = File(dir, "$INDEX_NAME.tmp")
        tmp.writeText(array.toString(), Charsets.UTF_8)
        val target = File(dir, INDEX_NAME)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun writeMeta(file: File, r: PatchHistoryRecord) {
        runCatching {
            file.writeText(JSONObject().apply {
                put("id", r.id)
                put("packageName", r.packageName)
                put("appName", r.appName)
                put("versionName", r.versionName)
                put("versionCode", r.versionCode)
                put("savedAt", r.savedAt)
                put("fileName", r.fileName)
                put("payloadName", r.payloadName)
                put("mimeType", r.mimeType)
                put("sizeBytes", r.sizeBytes)
                put("split", r.split)
                put("engine", r.engine)
                put("bypassType", r.bypassType)
                put("bypassAlias", r.bypassAlias)
                put("dynamicMode", r.dynamicMode)
                put("standalone", r.standalone)
            }.toString(), Charsets.UTF_8)
        }
    }
}
