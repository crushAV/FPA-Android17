package `fun`.fpa.ui.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap

/**
 * 首页列表里的一个已 Patch 应用。
 *
 * 全部字段不可变，图标在数据层一次性解码成 [ImageBitmap]，
 * 列表重组时不会重复访问 PackageManager。
 */
@Immutable
data class AppItem(
    val packageName: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val coreDesc: String,
    val patchVersionCode: Long,
    val icon: ImageBitmap?,
    val apkPath: String,
    val splitPath: List<String>,
)

/** 首页界面状态。 */
@Immutable
data class HomeUiState(
    val loading: Boolean = true,
    val apps: List<AppItem> = emptyList(),
    val query: String = "",
    val error: String? = null,
    val shizukuEnabled: Boolean = false,
    val shizukuGranted: Boolean = false,
) {
    /** 按包名/应用名过滤后的列表，查询为空时直接返回原列表。 */
    val visibleApps: List<AppItem>
        get() = if (query.isBlank()) {
            apps
        } else {
            apps.filter {
                it.name.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
        }
}

/** 数据层结果：成功携带列表，失败携带可直接展示的原因。 */
sealed interface AppListResult {
    data class Success(val apps: List<AppItem>) : AppListResult
    data class Failure(val message: String) : AppListResult
}
