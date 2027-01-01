package fpa.ui.pages

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/** 模块仓库列表页宿主（Compose 重写，替代原来的 XML 版 RepoAct）。 */
class RepoAct : ComponentActivity() {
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
