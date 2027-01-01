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
 * Android 14+（含 Android 17）统一通过 overrideActivityTransition 设置二级页转场：
 * 在 Android 15+ 的预测性返回手势中，系统会按手势进度驱动这里注册的 CLOSE 动画，
 * 实现跨 Activity 的跟手侧滑与渐隐；不再因为 16/17 跳过覆盖导致退化成系统默认动画。
 * 低版本由主题动画样式兜底。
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
