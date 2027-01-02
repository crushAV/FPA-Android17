package `fun`.fpa.utils

import android.content.Context
import `fun`.fpa.FPAApp
import `fun`.fpa.provider.SignatureProvider
import `fun`.fpa.scope.ModuleScopeProvider
import java.io.File

/**
 * 应用缓存与数据清理工具。
 * 清理缓存只删除 cacheDir / externalCacheDir；清理数据会清除全部 SharedPreferences、
 * 自定义签名、补丁临时文件与缓存，但保留 fp.dex（运行时辅助 dex，下次启动也会重建）。
 */
object AppDataCleaner {

    /** 计算缓存目录当前占用大小（字节）。 */
    fun cacheSize(context: Context): Long {
        var total = 0L
        for (dir in cacheDirs(context)) {
            total += sizeOf(dir)
        }
        return total
    }

    /** 清理缓存目录并返回释放的字节数。 */
    fun clearCache(context: Context): Long {
        var freed = 0L
        for (dir in cacheDirs(context)) {
            freed += deleteChildren(dir)
        }
        return freed
    }

    /**
     * 清除本应用的全部本地数据。
     * 会清理 SharedPreferences、filesDir（保留 fp.dex）、databases、cacheDir、externalFilesDir/ externalCacheDir。
     * 完成后重新释放内置签名，保证应用仍可直接打补丁。
     */
    fun clearData(context: Context) {
        val appContext = context.applicationContext
        clearSharedPreferences(appContext)

        val filesDir = appContext.filesDir
        if (filesDir != null && filesDir.isDirectory) {
            filesDir.listFiles()?.forEach { child ->
                if (child.name != "fp.dex") {
                    child.deleteTree()
                }
            }
        }
        appContext.getDir("databases", Context.MODE_PRIVATE)?.let { deleteChildren(it) }
        for (dir in cacheDirs(appContext)) {
            deleteChildren(dir)
        }
        appContext.getExternalFilesDir(null)?.let { deleteChildren(it) }
        appContext.noBackupFilesDir?.let { deleteChildren(it) }
        try {
            ModuleScopeProvider.clearAllScopeFiles()
        } catch (_: Throwable) {
        }

        // 恢复随包内置的两个默认签名，效果与刚安装一致。
        try {
            SignatureProvider.ensureBuiltinSignature()
        } catch (_: Throwable) {
        }
    }

    private fun cacheDirs(context: Context): List<File> {
        val dirs = ArrayList<File>(2)
        context.cacheDir?.let { dirs.add(it) }
        try {
            context.externalCacheDir?.let { dirs.add(it) }
        } catch (_: Throwable) {
        }
        return dirs
    }

    private fun clearSharedPreferences(context: Context) {
        val names = LinkedHashSet<String>()
        names.add("CONFIG")
        names.add("fpa_ui")
        names.add("repo_cache")
        val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        prefsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".xml")) {
                names.add(file.name.removeSuffix(".xml"))
            }
        }
        for (name in names) {
            try {
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            } catch (_: Throwable) {
            }
        }
        if (prefsDir.isDirectory) {
            prefsDir.listFiles()?.forEach { it.deleteTree() }
        }
        // 让全局 Context 持有的旧偏好也同步失效（语言在 recreate 后按空偏好重新读取）。
        val globalContext = FPAApp.appContext
        if (globalContext != null && globalContext !== context) {
            for (name in names) {
                try {
                    globalContext.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
                } catch (_: Throwable) {
                }
            }
        }
        fpa.ui.theme.ThemePreferences.invalidateCache()
    }

    private fun deleteChildren(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (!dir.isDirectory) return 0L
        var freed = 0L
        dir.listFiles()?.forEach { child ->
            freed += sizeOf(child)
            child.deleteTree()
        }
        return freed
    }

    private fun sizeOf(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        var total = 0L
        file.listFiles()?.forEach { total += sizeOf(it) }
        return total
    }

    private fun File.deleteTree(): Boolean {
        if (isDirectory) {
            listFiles()?.forEach { it.deleteTree() }
        }
        return try {
            delete()
        } catch (_: Throwable) {
            false
        }
    }
}
