package fpa.ui.pages

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import fpa.ui.FpaActivity

/** 补丁历史页宿主（参考 XPatch PatchHistoryScreen，使用 FPA 二级页主题）。 */
class PatchHistoryActivity : FpaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FpaPageTheme {
                PatchHistoryScreen(onBack = { finish() })
            }
        }
    }
}
