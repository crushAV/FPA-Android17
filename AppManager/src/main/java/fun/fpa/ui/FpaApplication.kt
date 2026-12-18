package `fun`.fpa.ui

import android.content.Context
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import `fun`.fpa.FPAApp
import `fun`.fpa.ui.data.ThemeRepository

/**
 * 应用入口。
 *
 * 业务初始化仍由 [FPAApp] 负责（静态上下文、fp.dex 释放、内置签名、仓库预热都被大量
 * Java 代码直接引用），这里只承担两件事：
 * 1. 作为 Hilt 的 `@HiltAndroidApp` 入口，让 Compose 界面的 ViewModel / Repository 走依赖注入；
 * 2. 启动时把持久化的主题模式应用到平台，保证旧 XML 页面也跟随同一套日夜模式。
 */
@HiltAndroidApp
open class FpaApplication : FPAApp() {

    @Inject
    lateinit var themeRepository: ThemeRepository

    override fun onCreate() {
        super.onCreate()
        // Hilt 生成的基类会在调用本方法前完成成员注入，这里可以直接用 themeRepository，
        // 把持久化的日夜模式同步给尚未迁移的 XML 页面。
        if (::themeRepository.isInitialized) {
            themeRepository.applyPlatformTheme()
        }
    }

    companion object {
        /** 从任意 Context 拿到 Application 实例。 */
        fun of(context: Context): FpaApplication =
            context.applicationContext as FpaApplication
    }
}
