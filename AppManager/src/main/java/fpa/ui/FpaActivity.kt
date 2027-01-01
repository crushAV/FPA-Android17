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
 * Android 14+ 统一通过 overrideActivityTransition 设置二级页转场，
 * 配合 manifest 的 enableOnBackInvokedCallback，兼容 Android 17 的预测性返回；
 * 低版本由主题的 windowAnimationStyle 提供同类转场。
 */
open class FpaActivity : ComponentActivity() {
    protected open val usePageTransitions: Boolean = true

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (usePageTransitions && Build.VERSION.SDK_INT >= 34) {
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
