package `fun`.fpa.ui.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.provider.IAppInfoProvider
import `fun`.fpa.ui.model.AppItem
import `fun`.fpa.ui.model.AppListResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 已 Patch 应用仓库。
 *
 * 只做「取数据 + 转成 UI 模型」，不持有界面状态；扫描走 IO 线程，
 * 图标在这里一次性转成 [ImageBitmap]，UI 层不再碰 Drawable/PackageManager。
 */
@Singleton
class AppRepository @Inject constructor(
    @ApplicationContext context: Context,
) {

    private val appContext: Context = context.applicationContext

    /**
     * 扫描设备上所有带 FPA 补丁的应用。
     *
     * 取不到 provider 通常是没有 Shizuku/Root 权限，此时返回可读的失败原因。
     */
    suspend fun loadPatchedApps(): AppListResult = withContext(Dispatchers.IO) {
        val provider = try {
            IAppInfoProvider.checkAndGetProvider(appContext)
        } catch (throwable: Throwable) {
            null
        } ?: return@withContext AppListResult.Failure(
            "读取应用列表失败：请确认 Shizuku 已启动并已授权，或设备已 Root"
        )

        try {
            val items = ArrayList<AppItem>()
            for (info in provider.queryAllAppInfo()) {
                val packageName = info.packageName ?: continue
                val apkPath = info.apkPath ?: continue
                val patchInfo = try {
                    AppHelper.checkApkIsPatched(apkPath)
                } catch (throwable: Throwable) {
                    null
                } ?: continue

                items += AppItem(
                    packageName = packageName,
                    name = info.name ?: packageName,
                    versionName = info.versionName ?: "",
                    versionCode = info.versionCode,
                    coreDesc = hookCoreDesc(patchInfo.core_type),
                    patchVersionCode = patchInfo.vercode,
                    icon = iconOf(provider, packageName),
                    apkPath = apkPath,
                    splitPath = info.splitPath?.filterNotNull() ?: emptyList(),
                )
            }
            AppListResult.Success(items.sortedBy { it.name.lowercase() })
        } catch (throwable: Throwable) {
            AppListResult.Failure("扫描应用失败：${throwable.message ?: throwable.javaClass.simpleName}")
        }
    }

    private fun iconOf(provider: IAppInfoProvider, packageName: String?): ImageBitmap? {
        if (packageName == null) {
            return null
        }
        val drawable = try {
            provider.getAppIconByPackageName(packageName)
        } catch (throwable: Throwable) {
            null
        } ?: return null
        return drawable.toImageBitmap(ICON_SIZE)
    }

    private fun hookCoreDesc(coreType: Int): String = when (coreType) {
        PatchConfig.HOOK_CORE_LSPLANT -> "LSPlant"
        PatchConfig.HOOK_CORE_PINE -> "Pine"
        PatchConfig.HOOK_CORE_LSPLANT_NOINLINE -> "LSPlantNoInline"
        else -> "未知"
    }

    private companion object {
        /** 列表图标只需要显示尺寸，144px 在高密度屏上也不糊。 */
        const val ICON_SIZE = 144
    }
}

/** 把应用图标画到固定尺寸的位图上，避免列表滚动时反复 decode。 */
private fun Drawable.toImageBitmap(size: Int): ImageBitmap? = try {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, size, size)
    draw(canvas)
    bitmap.asImageBitmap()
} catch (throwable: Throwable) {
    null
}
