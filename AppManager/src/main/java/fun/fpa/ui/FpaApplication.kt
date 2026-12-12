package fun.fpa.ui

import dagger.hilt.android.HiltAndroidApp
import fun.fpa.FPAApp

/**
 * Hilt 入口。
 *
 * 业务初始化仍由 [FPAApp] 负责（静态状态、签名解包、仓库预热都被大量 Java 代码直接引用），
 * 这里只作为 Application 的子类挂上 @HiltAndroidApp，Manifest 指向本类。
 */
@HiltAndroidApp
class FpaApplication : FPAApp()
