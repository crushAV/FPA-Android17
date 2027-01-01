package fpa.ui.pages

import android.os.Bundle
import fpa.ui.FpaActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/** 模块仓库列表页宿主（Compose 重写，替代原来的 XML 版 RepoAct）。 */
class RepoAct : FpaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FpaPageTheme {
                RepoListScreen(onBack = { finish() })
            }
        }
    }
}
