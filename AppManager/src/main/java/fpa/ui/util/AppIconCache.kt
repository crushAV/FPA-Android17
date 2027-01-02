package fpa.ui.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** 把 Drawable 转成 Compose 用的 ImageBitmap（列表图标默认 128px）。 */
fun drawableToImageBitmap(drawable: Drawable?, size: Int = 128): ImageBitmap? {
    if (drawable == null) return null
    return try {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        bitmap.asImageBitmap()
    } catch (t: Throwable) {
        null
    }
}

/**
 * 有界图标缓存：键必须包含包名与版本号（如 "pkg#versionCode"），
 * 避免应用升级换图标后仍命中旧 Bitmap；最多保留 64 个 128px 图标。
 */
private val appIconCache = object : LruCache<String, ImageBitmap>(64) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = 1
}

fun cachedAppIcon(cacheKey: String, load: () -> Drawable?): ImageBitmap? {
    appIconCache.get(cacheKey)?.let { return it }
    val bitmap = drawableToImageBitmap(load()) ?: return null
    appIconCache.put(cacheKey, bitmap)
    return bitmap
}
