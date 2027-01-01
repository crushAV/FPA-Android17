package fpa.ui

import android.content.Context
import androidx.activity.ComponentActivity
import `fun`.fpa.utils.AppLanguage

/**
 * 所有界面的基类：创建时按语言设置包装 BaseContext，
 * 这样在工具页切换语言后 recreate 即可让整个应用生效。
 */
open class FpaActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }
}
