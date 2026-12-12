package `fun`.fpa.ui

import android.content.Context
import `fun`.fpa.ui.data.AppRepository

/**
 * 进程级依赖容器。
 *
 * 项目里绝大部分业务代码仍是 Java 且大量使用静态状态，引入注解式 DI 框架收益有限、
 * 与 AGP 9 的注解处理链路冲突较多，这里用最小实现完成依赖装配：Application 持有一份，
 * ViewModel 通过工厂取用。
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    val appRepository: AppRepository by lazy { AppRepository(appContext) }
}
