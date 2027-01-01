package `fun`.fpa.utils

import android.content.Context
import android.util.Log
import fpa.ui.theme.AccentPreset
import fpa.ui.theme.DensityLevel
import fpa.ui.theme.GlassIntensity
import fpa.ui.theme.ThemeMode
import fpa.ui.theme.ThemePreferences
import fpa.ui.theme.ThemeSettings
import `fun`.fpa.BuildConfig
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.PatchPresetStore
import `fun`.fpa.patcher.PresetImportStats
import `fun`.fpa.scope.ModuleScopeProvider
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class BackupPreview(
    val exportedAt: Long,
    val appVersion: String,
    val presetIncoming: Int,
    val presetNew: Int,
    val presetOverwrite: Int,
    val scopeTargetCount: Int,
    val hasTheme: Boolean,
    val configKeyCount: Int
)

data class BackupImportResult(
    val presets: PresetImportStats,
    val scopeTargets: Int,
    val configKeys: Int,
    val themeRestored: Boolean
)

enum class BackupImportMode {
    MERGE,
    REPLACE
}

private data class BackupConfigPayload(
    val hasLanguage: Boolean = false,
    val language: String? = null,
    val hasEngine: Boolean = false,
    val engine: Int? = null,
    val hasSignId: Boolean = false,
    val signId: String? = null,
    val hasSignIndex: Boolean = false,
    val signIndex: Int? = null
) {
    val fieldCount: Int
        get() = listOf(hasLanguage, hasEngine, hasSignId, hasSignIndex).count { it }
}

private data class BackupExportDir(val uri: String, val label: String)

/**
 * 备份与迁移中心：导出/导入 .fpa-backup.json。
 * 默认只导出预设、作用域、外观、通用偏好与导出目录设置，
 * 不包含任何签名 jks 私钥、证书库或密码。
 */
object BackupManager {
    private const val TAG = "BackupManager"
    private const val FORMAT = "fpa-backup"
    private const val SCHEMA = 1
    private const val MAX_BACKUP_SIZE = 4 * 1024 * 1024

    private const val PREFS_CONFIG = "CONFIG"
    private const val PREFS_EXPORT = "fpa_export"
    private const val KEY_ENGINE = "bypassSignEngine"
    private const val KEY_SIGN_ID = "useSignConfigId"
    private const val KEY_SIGN_INDEX = "useSignConfig"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_EXPORT_URI = "export_tree_uri"
    private const val KEY_EXPORT_LABEL = "export_tree_label"

    fun suggestedFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "FPA-backup-$stamp.fpa-backup.json"
    }

    /** 生成完整备份 JSON，包含格式版本、应用版本与 SHA-256 校验和。 */
    fun buildBackup(context: Context): String {
        val appContext = context.applicationContext
        val payload = JSONObject()
        payload.put("exportedAt", System.currentTimeMillis())
        payload.put("appVersion", BuildConfig.VERSION_NAME)
        payload.put("presets", PatchPresetStore.exportPayload(appContext))
        payload.put("scopes", ModuleScopeProvider.exportScopesForBackup())
        payload.put("theme", themeToJson(ThemePreferences(appContext).load()))
        payload.put("config", configToJson(appContext))
        payload.put("exportDir", exportDirToJson(appContext))
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("schema", SCHEMA)
        root.put("payload", payload)
        root.put("checksum", checksum(payload))
        return root.toString(2)
    }

    fun preview(context: Context, json: String): BackupPreview {
        val appContext = context.applicationContext
        val payload = validateAndExtract(json)
        val presetPreview = PatchPresetStore.previewImport(appContext, payload.getJSONObject("presets"))
        val scopeCount = ModuleScopeProvider.validateScopesForBackup(payload.getJSONObject("scopes"))
        val config = parseConfig(payload.getJSONObject("config"))
        return BackupPreview(
            exportedAt = payload.optLong("exportedAt", 0L),
            appVersion = payload.optString("appVersion", ""),
            presetIncoming = presetPreview.incomingCount,
            presetNew = presetPreview.newCount,
            presetOverwrite = presetPreview.overwriteCount,
            scopeTargetCount = scopeCount,
            hasTheme = payload.optJSONObject("theme") != null,
            configKeyCount = config.fieldCount
        )
    }

    /**
     * 导入备份。导入前会先在内存中生成当前配置快照，任一环节失败尝试整体回滚并抛出 BackupException。
     */
    fun importBackup(context: Context, json: String, mode: BackupImportMode): BackupImportResult {
        val appContext = context.applicationContext
        val payload = validateAndExtract(json)
        val snapshotJson = buildBackup(appContext)
        try {
            return applyPayload(appContext, payload, mode == BackupImportMode.MERGE)
        } catch (t: Throwable) {
            Log.e(TAG, "import backup failed, rolling back", t)
            try {
                val snapshotRoot = JSONObject(snapshotJson)
                applyPayload(appContext, snapshotRoot.getJSONObject("payload"), merge = false)
            } catch (rollbackError: Throwable) {
                Log.e(TAG, "rollback snapshot failed", rollbackError)
            }
            if (t is BackupException) throw t
            throw BackupException(t.message ?: t.toString(), t)
        }
    }

    private fun applyPayload(context: Context, payload: JSONObject, merge: Boolean): BackupImportResult {
        // 全部结构先校验，避免写一半才发现损坏。
        val theme = parseTheme(payload.getJSONObject("theme"))
        val config = parseConfig(payload.getJSONObject("config"))
        val exportDir = parseExportDir(payload.optJSONObject("exportDir"))
        val presetsObj = payload.getJSONObject("presets")
        val scopesObj = payload.getJSONObject("scopes")
        if (presetsObj.optJSONArray("presets") == null) {
            throw BackupException("preset list missing")
        }
        ModuleScopeProvider.validateScopesForBackup(scopesObj)

        ThemePreferences(context).save(theme)
        applyConfig(context, config, merge)
        applyExportDir(context, exportDir, merge)
        val presetStats = PatchPresetStore.importPayload(context, presetsObj, merge)
        val scopeCount = ModuleScopeProvider.importScopesFromBackup(scopesObj, merge)
        return BackupImportResult(
            presets = presetStats,
            scopeTargets = scopeCount,
            configKeys = config.fieldCount,
            themeRestored = true
        )
    }

    private fun validateAndExtract(json: String): JSONObject {
        if (json.isEmpty() || json.length > MAX_BACKUP_SIZE) {
            throw BackupException("backup size invalid")
        }
        val root = try {
            JSONObject(json)
        } catch (t: Throwable) {
            throw BackupException("backup json invalid", t)
        }
        if (root.optString("format", "") != FORMAT) {
            throw BackupException("backup format unsupported")
        }
        if (root.optInt("schema", 0) != SCHEMA) {
            throw BackupException("backup schema unsupported")
        }
        val payload = root.optJSONObject("payload") ?: throw BackupException("backup payload missing")
        val expected = root.optString("checksum", "")
        if (expected.isEmpty() || expected != checksum(payload)) {
            throw BackupException("backup checksum mismatch")
        }
        val presets = payload.optJSONObject("presets") ?: throw BackupException("presets missing")
        if (presets.optJSONArray("presets") == null) {
            throw BackupException("preset array missing")
        }
        val scopes = payload.optJSONObject("scopes") ?: throw BackupException("scopes missing")
        val theme = payload.optJSONObject("theme") ?: throw BackupException("theme missing")
        val config = payload.optJSONObject("config") ?: throw BackupException("config missing")
        try {
            ModuleScopeProvider.validateScopesForBackup(scopes)
            parseTheme(theme)
            parseConfig(config)
            parseExportDir(payload.optJSONObject("exportDir"))
        } catch (t: Throwable) {
            throw BackupException("backup content invalid", t)
        }
        return payload
    }

    private fun themeToJson(settings: ThemeSettings): JSONObject {
        val obj = JSONObject()
        obj.put("mode", settings.mode.name)
        obj.put("dynamicColor", settings.dynamicColor)
        obj.put("accent", settings.accent.name)
        obj.put("glass", settings.glass.name)
        obj.put("density", settings.density.name)
        obj.put("showTabLabels", settings.showTabLabels)
        obj.put("haptics", settings.haptics)
        obj.put("customAccentArgb", settings.customAccentArgb)
        obj.put("animationFollowsAccent", settings.animationFollowsAccent)
        obj.put("animationArgb", settings.animationArgb)
        return obj
    }

    private fun parseTheme(obj: JSONObject): ThemeSettings {
        val mode = ThemeMode.entries.firstOrNull { it.name == obj.optString("mode", "") } ?: ThemeMode.System
        val accent = AccentPreset.entries.firstOrNull { it.name == obj.optString("accent", "") } ?: AccentPreset.Blue
        val glass = GlassIntensity.entries.firstOrNull { it.name == obj.optString("glass", "") }
            ?: GlassIntensity.Standard
        val density = DensityLevel.entries.firstOrNull { it.name == obj.optString("density", "") }
            ?: DensityLevel.Standard
        return ThemeSettings(
            mode = mode,
            dynamicColor = obj.optBoolean("dynamicColor", false),
            accent = accent,
            glass = glass,
            density = density,
            showTabLabels = obj.optBoolean("showTabLabels", true),
            haptics = obj.optBoolean("haptics", true),
            customAccentArgb = obj.optInt("customAccentArgb", 0),
            animationFollowsAccent = obj.optBoolean("animationFollowsAccent", true),
            animationArgb = obj.optInt("animationArgb", 0)
        )
    }

    private fun configToJson(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS_CONFIG, Context.MODE_PRIVATE)
        val obj = JSONObject()
        obj.put(KEY_LANGUAGE, AppLanguage.read(context))
        obj.put(KEY_ENGINE, PatchConfig.normalizeBypassEngine(prefs.getInt(KEY_ENGINE, PatchConfig.BYPASS_ENGINE_FPA)))
        obj.put(KEY_SIGN_ID, prefs.getString(KEY_SIGN_ID, "").orEmpty())
        obj.put(KEY_SIGN_INDEX, prefs.getInt(KEY_SIGN_INDEX, 0).coerceAtLeast(0))
        return obj
    }

    private fun parseConfig(obj: JSONObject): BackupConfigPayload {
        return BackupConfigPayload(
            hasLanguage = obj.has(KEY_LANGUAGE),
            language = if (obj.has(KEY_LANGUAGE)) AppLanguage.normalize(obj.optString(KEY_LANGUAGE, "")) else null,
            hasEngine = obj.has(KEY_ENGINE),
            engine = if (obj.has(KEY_ENGINE)) PatchConfig.normalizeBypassEngine(obj.optInt(KEY_ENGINE, 0)) else null,
            hasSignId = obj.has(KEY_SIGN_ID),
            signId = if (obj.has(KEY_SIGN_ID)) obj.optString(KEY_SIGN_ID, "") else null,
            hasSignIndex = obj.has(KEY_SIGN_INDEX),
            signIndex = if (obj.has(KEY_SIGN_INDEX)) obj.optInt(KEY_SIGN_INDEX, 0).coerceAtLeast(0) else null
        )
    }

    private fun applyConfig(context: Context, config: BackupConfigPayload, merge: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_CONFIG, Context.MODE_PRIVATE)
        if (!merge) {
            prefs.edit()
                .remove(KEY_ENGINE)
                .remove(KEY_SIGN_ID)
                .remove(KEY_SIGN_INDEX)
                .remove(KEY_LANGUAGE)
                .apply()
            AppLanguage.write(context, config.language ?: AppLanguage.TAG_SYSTEM)
        } else if (config.language != null) {
            AppLanguage.write(context, config.language)
        }
        val editor = prefs.edit()
        if (config.engine != null) editor.putInt(KEY_ENGINE, config.engine)
        if (config.signId != null) editor.putString(KEY_SIGN_ID, config.signId)
        if (config.signIndex != null) editor.putInt(KEY_SIGN_INDEX, config.signIndex)
        editor.apply()
    }

    private fun exportDirToJson(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS_EXPORT, Context.MODE_PRIVATE)
        val obj = JSONObject()
        val uri = prefs.getString(KEY_EXPORT_URI, "").orEmpty()
        val label = prefs.getString(KEY_EXPORT_LABEL, "").orEmpty()
        obj.put("uri", uri)
        obj.put("label", label)
        return obj
    }

    private fun parseExportDir(obj: JSONObject?): BackupExportDir? {
        if (obj == null) return null
        return BackupExportDir(
            uri = obj.optString("uri", "").trim(),
            label = obj.optString("label", "").trim()
        )
    }

    private fun applyExportDir(context: Context, exportDir: BackupExportDir?, merge: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_EXPORT, Context.MODE_PRIVATE)
        if (exportDir == null || exportDir.uri.isEmpty()) {
            if (!merge) prefs.edit().remove(KEY_EXPORT_URI).remove(KEY_EXPORT_LABEL).apply()
            return
        }
        prefs.edit()
            .putString(KEY_EXPORT_URI, exportDir.uri)
            .putString(KEY_EXPORT_LABEL, exportDir.label)
            .apply()
    }

    private fun checksum(payload: JSONObject): String = BackupCodec.checksum(payload)
}
