package `fun`.fpa.patcher

import android.content.Context
import android.util.Log
import `fun`.fpa.utils.FileUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 预置中固化的单条内置模块信息。 */
data class PatchPresetEmbedded(
    val packageName: String,
    val apkPath: String,
    val apiLevel: Int
)

/**
 * 修补预设：只保存与具体 APK 无关、可在不同目标上套用的配置。
 * 源 APK、Split、版本号与输出路径每次按当前选择决定，不写入预设。
 */
data class PatchPreset(
    val id: String = "",
    val name: String = "",
    val hookCore: Int = PatchConfig.HOOK_CORE_LSPLANT,
    val bypassEngine: Int = PatchConfig.BYPASS_ENGINE_FPA,
    val bypassType: Int = PatchConfig.BYPASS_SIGN_SECCOMP,
    val signId: String = "",
    val signIndex: Int = 0,
    val injectFileProvider: Boolean = false,
    val useDynamicLoader: Boolean = false,
    val standalone: Boolean = false,
    val embeddedModules: List<PatchPresetEmbedded> = emptyList()
) {
    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("name", name)
        obj.put("hookCore", hookCore)
        obj.put("bypassEngine", bypassEngine)
        obj.put("bypassType", bypassType)
        obj.put("signId", signId)
        obj.put("signIndex", signIndex)
        obj.put("injectFileProvider", injectFileProvider)
        obj.put("useDynamicLoader", useDynamicLoader)
        obj.put("standalone", standalone)
        val modules = JSONArray()
        for (module in embeddedModules) {
            val item = JSONObject()
            item.put("packageName", module.packageName)
            item.put("apkPath", module.apkPath)
            item.put("apiLevel", module.apiLevel)
            modules.put(item)
        }
        obj.put("embeddedModules", modules)
        return obj
    }

    companion object {
        private const val MAX_NAME_LENGTH = 40
        private const val MAX_EMBEDDED_MODULES = 64

        fun normalizeName(raw: String): String {
            val collapsed = raw.trim().replace(Regex("\\s+"), " ")
            return if (collapsed.length <= MAX_NAME_LENGTH) collapsed else collapsed.substring(0, MAX_NAME_LENGTH)
        }

        fun sanitize(preset: PatchPreset): PatchPreset {
            val engine = PatchConfig.normalizeBypassEngine(preset.bypassEngine)
            val embedded = ArrayList<PatchPresetEmbedded>()
            for (module in preset.embeddedModules) {
                if (embedded.size >= MAX_EMBEDDED_MODULES) break
                val pkg = module.packageName.trim()
                val path = module.apkPath.trim()
                if (pkg.isEmpty() || path.isEmpty()) continue
                embedded.add(
                    PatchPresetEmbedded(
                        packageName = pkg,
                        apkPath = path,
                        apiLevel = if (module.apiLevel > 0) module.apiLevel else 1
                    )
                )
            }
            return preset.copy(
                id = preset.id.trim(),
                name = normalizeName(preset.name),
                hookCore = PatchConfig.normalizeHookCore(preset.hookCore),
                bypassEngine = engine,
                bypassType = PatchConfig.coerceBypassType(engine, preset.bypassType),
                signId = preset.signId.trim(),
                signIndex = if (preset.signIndex < 0) 0 else preset.signIndex,
                embeddedModules = embedded
            )
        }

        fun fromConfig(
            config: PatchConfig,
            signId: String,
            signIndex: Int,
            name: String,
            id: String = ""
        ): PatchPreset {
            val embedded = ArrayList<PatchPresetEmbedded>()
            for (module in config.embeddedModules) {
                embedded.add(
                    PatchPresetEmbedded(
                        packageName = module.packageName ?: "",
                        apkPath = module.apkPath ?: "",
                        apiLevel = module.apiLevel
                    )
                )
            }
            return sanitize(
                PatchPreset(
                    id = id,
                    name = name,
                    hookCore = config.hook_core,
                    bypassEngine = config.bypass_sign_engine,
                    bypassType = config.bypass_sign_type,
                    signId = signId,
                    signIndex = signIndex,
                    injectFileProvider = config.inject_file_provider,
                    useDynamicLoader = config.useDynamicLoader,
                    standalone = config.standalone,
                    embeddedModules = embedded
                )
            )
        }

        fun fromJson(obj: JSONObject, requireName: Boolean = true): PatchPreset? {
            val name = normalizeName(obj.optString("name", ""))
            if (requireName && name.isEmpty()) return null
            val modules = ArrayList<PatchPresetEmbedded>()
            val array = obj.optJSONArray("embeddedModules")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val pkg = item.optString("packageName", "").trim()
                    val path = item.optString("apkPath", "").trim()
                    if (pkg.isEmpty() || path.isEmpty()) continue
                    modules.add(
                        PatchPresetEmbedded(
                            packageName = pkg,
                            apkPath = path,
                            apiLevel = item.optInt("apiLevel", 1)
                        )
                    )
                }
            }
            return sanitize(
                PatchPreset(
                    id = obj.optString("id", "").trim(),
                    name = name,
                    hookCore = obj.optInt("hookCore", PatchConfig.HOOK_CORE_LSPLANT),
                    bypassEngine = obj.optInt("bypassEngine", PatchConfig.BYPASS_ENGINE_FPA),
                    bypassType = obj.optInt("bypassType", PatchConfig.BYPASS_SIGN_SECCOMP),
                    signId = obj.optString("signId", ""),
                    signIndex = obj.optInt("signIndex", 0),
                    injectFileProvider = obj.optBoolean("injectFileProvider", false),
                    useDynamicLoader = obj.optBoolean("useDynamicLoader", false),
                    standalone = obj.optBoolean("standalone", false),
                    embeddedModules = modules
                )
            )
        }
    }
}

data class PresetStoreState(
    val presets: List<PatchPreset> = emptyList(),
    val defaultId: String? = null,
    val lastUsed: PatchPreset? = null
)

data class PresetImportPreview(
    val incomingCount: Int = 0,
    val newCount: Int = 0,
    val overwriteCount: Int = 0
)

data class PresetImportStats(
    val added: Int = 0,
    val overwritten: Int = 0,
    val total: Int = 0
)

/** 预设本地存储：JSON 文件 + 原子写入 + 损坏回退，兼容备份中心导入导出。 */
object PatchPresetStore {
    private const val TAG = "PatchPresetStore"
    private const val FILE_NAME = "patch_presets.json"
    private const val SCHEMA = 1
    private const val MAX_PRESETS = 64

    private fun storeFile(context: Context): File = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun loadState(context: Context): PresetStoreState {
        val file = storeFile(context)
        if (!file.isFile) return PresetStoreState()
        return try {
            val raw = FileUtils.readString(file.absolutePath) ?: return PresetStoreState()
            if (raw.isBlank()) return PresetStoreState()
            val root = JSONObject(raw)
            if (root.optInt("schema", 0) != SCHEMA) return PresetStoreState()
            val presets = ArrayList<PatchPreset>()
            val array = root.optJSONArray("presets")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val preset = PatchPreset.fromJson(item) ?: continue
                    if (preset.id.isEmpty()) continue
                    if (presets.none { it.id == preset.id }) presets.add(preset)
                    if (presets.size >= MAX_PRESETS) break
                }
            }
            val defaultId = root.optString("defaultId", "").takeIf { id -> id.isNotEmpty() && presets.any { p -> p.id == id } }
            val lastUsed = root.optJSONObject("lastUsed")?.let { PatchPreset.fromJson(it, requireName = false) }
            PresetStoreState(presets = presets, defaultId = defaultId, lastUsed = lastUsed)
        } catch (t: Throwable) {
            Log.w(TAG, "load presets failed, fallback to empty", t)
            PresetStoreState()
        }
    }

    private fun writeState(context: Context, state: PresetStoreState) {
        val root = JSONObject()
        root.put("schema", SCHEMA)
        val array = JSONArray()
        for (preset in state.presets) array.put(preset.toJson())
        root.put("presets", array)
        if (state.defaultId.isNullOrEmpty()) root.put("defaultId", JSONObject.NULL)
        else root.put("defaultId", state.defaultId)
        if (state.lastUsed == null) root.put("lastUsed", JSONObject.NULL)
        else root.put("lastUsed", state.lastUsed.toJson())
        FileUtils.write(storeFile(context).absolutePath, root.toString())
    }

    @Synchronized
    fun list(context: Context): List<PatchPreset> = loadState(context).presets

    @Synchronized
    fun defaultPreset(context: Context): PatchPreset? {
        val state = loadState(context)
        val id = state.defaultId ?: return null
        return state.presets.firstOrNull { it.id == id }
    }

    @Synchronized
    fun lastUsed(context: Context): PatchPreset? = loadState(context).lastUsed

    @Synchronized
    fun save(context: Context, preset: PatchPreset): PatchPreset {
        val clean = PatchPreset.sanitize(preset)
        require(clean.name.isNotEmpty()) { "preset name is empty" }
        val state = loadState(context)
        val saved = if (clean.id.isEmpty()) clean.copy(id = UUID.randomUUID().toString()) else clean
        val merged = ArrayList<PatchPreset>()
        var replaced = false
        for (existing in state.presets) {
            if (existing.id == saved.id) {
                merged.add(saved)
                replaced = true
            } else {
                merged.add(existing)
            }
        }
        if (!replaced) merged.add(0, saved)
        while (merged.size > MAX_PRESETS) merged.removeAt(merged.size - 1)
        val defaultId = state.defaultId?.takeIf { id -> merged.any { it.id == id } }
        writeState(context, state.copy(presets = merged, defaultId = defaultId))
        return saved
    }

    @Synchronized
    fun delete(context: Context, id: String): Boolean {
        val state = loadState(context)
        val merged = state.presets.filterNot { it.id == id }
        if (merged.size == state.presets.size) return false
        writeState(
            context,
            state.copy(
                presets = merged,
                defaultId = state.defaultId?.takeIf { id -> merged.any { p -> p.id == id } }
            )
        )
        return true
    }

    @Synchronized
    fun rename(context: Context, id: String, newName: String): PatchPreset? {
        val name = PatchPreset.normalizeName(newName)
        if (name.isEmpty()) return null
        val state = loadState(context)
        val target = state.presets.firstOrNull { it.id == id } ?: return null
        val updated = target.copy(name = name)
        writeState(context, state.copy(presets = state.presets.map { if (it.id == id) updated else it }))
        return updated
    }

    @Synchronized
    fun setDefault(context: Context, id: String): Boolean {
        val state = loadState(context)
        if (state.presets.none { it.id == id }) return false
        writeState(context, state.copy(defaultId = id))
        return true
    }

    @Synchronized
    fun clearDefault(context: Context) {
        val state = loadState(context)
        writeState(context, state.copy(defaultId = null))
    }

    @Synchronized
    fun markLastUsed(context: Context, preset: PatchPreset) {
        try {
            val state = loadState(context)
            writeState(context, state.copy(lastUsed = PatchPreset.sanitize(preset)))
        } catch (t: Throwable) {
            Log.w(TAG, "markLastUsed failed", t)
        }
    }

    @Synchronized
    fun exportPayload(context: Context): JSONObject {
        val state = loadState(context)
        val obj = JSONObject()
        val array = JSONArray()
        for (preset in state.presets) array.put(preset.toJson())
        obj.put("presets", array)
        if (state.defaultId.isNullOrEmpty()) obj.put("defaultId", JSONObject.NULL)
        else obj.put("defaultId", state.defaultId)
        if (state.lastUsed == null) obj.put("lastUsed", JSONObject.NULL)
        else obj.put("lastUsed", state.lastUsed.toJson())
        return obj
    }

    private fun parseIncoming(obj: JSONObject): List<PatchPreset> {
        val result = ArrayList<PatchPreset>()
        val array = obj.optJSONArray("presets") ?: return result
        val seen = HashSet<String>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val parsed = PatchPreset.fromJson(item) ?: continue
            val preset = if (parsed.id.isEmpty()) parsed.copy(id = UUID.randomUUID().toString()) else parsed
            if (!seen.add(preset.id)) continue
            result.add(preset)
            if (result.size >= MAX_PRESETS) break
        }
        return result
    }

    @Synchronized
    fun previewImport(context: Context, obj: JSONObject): PresetImportPreview {
        val state = loadState(context)
        val incoming = parseIncoming(obj)
        val existingIds = state.presets.map { it.id }.toSet()
        val overwrite = incoming.count { it.id in existingIds }
        return PresetImportPreview(
            incomingCount = incoming.size,
            newCount = incoming.size - overwrite,
            overwriteCount = overwrite
        )
    }

    @Synchronized
    fun importPayload(context: Context, obj: JSONObject, merge: Boolean): PresetImportStats {
        val state = loadState(context)
        val incoming = parseIncoming(obj)
        val existingIds = state.presets.map { it.id }.toSet()
        val added = incoming.count { it.id !in existingIds }
        val overwritten = if (merge) incoming.size - added else incoming.count { it.id in existingIds }
        val combined = if (merge) {
            val map = LinkedHashMap<String, PatchPreset>()
            for (preset in state.presets) map[preset.id] = preset
            for (preset in incoming) map[preset.id] = preset
            map.values.toList()
        } else {
            incoming
        }.take(MAX_PRESETS)
        val incomingDefault = if (obj.isNull("defaultId")) null else obj.optString("defaultId", "").takeIf { it.isNotEmpty() }
        val defaultId = when {
            !merge -> incomingDefault?.takeIf { id -> combined.any { it.id == id } }
            incomingDefault != null -> incomingDefault.takeIf { id -> combined.any { it.id == id } }
            else -> state.defaultId?.takeIf { id -> combined.any { it.id == id } }
        }
        val incomingLastUsed = if (obj.isNull("lastUsed")) null else obj.optJSONObject("lastUsed")?.let { PatchPreset.fromJson(it, requireName = false) }
        val lastUsed = if (merge) (incomingLastUsed ?: state.lastUsed) else incomingLastUsed
        writeState(context, PresetStoreState(presets = combined, defaultId = defaultId, lastUsed = lastUsed))
        return PresetImportStats(added = added, overwritten = overwritten, total = combined.size)
    }
}
