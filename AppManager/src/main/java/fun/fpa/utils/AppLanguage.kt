package `fun`.fpa.utils

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * 应用内语言设置（移植自 NPatch 的语言切换）：
 * 跟随系统 / English / 中文（简体）/ 中文（喵喵）。
 *
 * 语言 tag 存在 CONFIG 偏好里，Application 与每个 Activity 在 attachBaseContext
 * 时都会用 [wrap] 包一层带 Locale 的 ConfigurationContext，切换后重建界面即可生效。
 */
object AppLanguage {
    private const val PREFS_NAME = "CONFIG"
    private const val KEY_LANGUAGE = "language"

    const val TAG_SYSTEM = ""
    const val TAG_ENGLISH = "en"
    const val TAG_SIMPLIFIED_CHINESE = "zh-CN"
    const val TAG_MEOW = "zh-MO"

    /** 与工具页语言列表一一对应的语言 tag。 */
    val TAGS = listOf(TAG_SYSTEM, TAG_ENGLISH, TAG_SIMPLIFIED_CHINESE, TAG_MEOW)

    /** 读取当前保存的语言 tag；未设置时返回跟随系统。 */
    @JvmStatic
    fun read(context: Context): String {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, TAG_SYSTEM) ?: TAG_SYSTEM
        return normalize(raw)
    }

    /** 保存语言 tag 并同步进程默认 Locale。 */
    @JvmStatic
    fun write(context: Context, tag: String) {
        val normalized = normalize(tag)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, normalized)
            .apply()
        applyDefaultLocale(normalized)
    }

    /** 把历史/异常 tag 归一化为受支持的四种之一。 */
    @JvmStatic
    fun normalize(tag: String): String {
        return when (tag) {
            TAG_SYSTEM, TAG_ENGLISH, TAG_SIMPLIFIED_CHINESE, TAG_MEOW -> tag
            "zh", "zh-Hans", "zh-CN", "zh_CN" -> TAG_SIMPLIFIED_CHINESE
            "zh-MO", "zh-mo", "zh-rMO", "zh-x-nya" -> TAG_MEOW
            else -> if (tag.startsWith("en", ignoreCase = true)) TAG_ENGLISH else TAG_SYSTEM
        }
    }

    /** 当前 tag 的展示名称（用于设置项摘要）。 */
    @JvmStatic
    fun displayName(context: Context, tag: String, systemLabel: String): String {
        return when (normalize(tag)) {
            TAG_ENGLISH -> "English"
            TAG_SIMPLIFIED_CHINESE -> "中文（简体）"
            TAG_MEOW -> "中文（喵喵）"
            else -> systemLabel
        }
    }

    /** 根据保存的语言包装 Context；跟随系统时原样返回。 */
    @JvmStatic
    fun wrap(base: Context): Context {
        val tag = read(base)
        applyDefaultLocale(tag)
        if (tag == TAG_SYSTEM) return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    private fun applyDefaultLocale(tag: String) {
        val locale = if (tag == TAG_SYSTEM) {
            Resources.getSystem().configuration.locales[0]
        } else {
            Locale.forLanguageTag(tag)
        }
        Locale.setDefault(locale)
    }
}
