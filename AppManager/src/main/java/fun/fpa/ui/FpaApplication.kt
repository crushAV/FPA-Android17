package `fun`.fpa.ui

import android.content.Context
import `fun`.fpa.FPAApp

/**
 * 应用入口。
 *
 * 业务初始化仍由 [FPAApp] 负责（静态上下文、fp.dex 释放、内置签名、仓库预热都被大量
 * Java 代码直接引用），这里只补一个极简依赖容器，供新界面取仓库实例，Manifest 指向本类。
 */
class FpaApplication : FPAApp() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    companion object {
        /** 从任意 Context 拿到 Application 实例。 */
        fun of(context: Context): FpaApplication =
            context.applicationContext as FpaApplication
    }
}
