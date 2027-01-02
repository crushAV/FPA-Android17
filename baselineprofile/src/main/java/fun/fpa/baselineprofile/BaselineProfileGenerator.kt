package fun.fpa.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FPA 主路径 Baseline Profile 生成器。
 *
 * 当前覆盖冷启动首页；后续接入 Macrobenchmark 自测时可继续在 collectBaselineProfile
 * 内通过 UiAutomator 扩展 Tab 切换、仓库列表、修补配置与返回路径。
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generate() {
        baselineProfileRule.collectBaselineProfile(packageName = "fun.fpa") {
            pressHome()
            startActivityAndWait()
        }
    }
}
