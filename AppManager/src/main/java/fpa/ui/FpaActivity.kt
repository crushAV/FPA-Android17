package fpa.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import `fun`.fpa.R
import `fun`.fpa.utils.AppLanguage

/**
 * 所有界面的基类：创建时按语言设置包装 BaseContext，
 * 这样在工具页切换语言后 recreate 即可让整个应用生效。
 *
 * Android 14/15 通过 overrideActivityTransition 设置二级页转场；
 * Android 16+（含 Android 17）不再覆盖页面转场，交给系统原生预测性返回动画，
 * 避免 overrideActivityTransition 与系统预测性返回手势冲突；低版本由主题动画样式兜底。
 */
open class FpaActivity : ComponentActivity() {
    protected open val usePageTransitions: Boolean = true

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (usePageTransitions && Build.VERSION.SDK_INT in 34..35) {
            overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN,
                R.anim.fpa_page_enter,
                R.anim.fpa_page_exit
            )
            overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE,
                R.anim.fpa_page_pop_enter,
                R.anim.fpa_page_pop_exit
            )
        }
        super.onCreate(savedInstanceState)
    }
}
