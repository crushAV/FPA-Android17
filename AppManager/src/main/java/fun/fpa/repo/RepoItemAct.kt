package `fun`.fpa.repo

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import fpa.ui.pages.FpaPageTheme
import fpa.ui.pages.RepoDetailScreen

/** 仓库详情页宿主（Compose 重写，替代原来的 XML 版 RepoItemAct）。 */
class RepoItemAct : ComponentActivity() {

    companion object {
        /** 仓库列表页写入的模块详情缓存，按包名索引。 */
        @JvmField
        val sModuleCache: HashMap<String, RepoData.ModuleInfo> = HashMap()

        /** 打开仓库详情页。 */
        @JvmStatic
        fun start(context: Context, pkg: String) {
            val intent = Intent(context, RepoItemAct::class.java)
            intent.putExtra("pkg", pkg)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val pkg = intent.getStringExtra("pkg")
        if (pkg.isNullOrEmpty()) {
            finish()
            return
        }
        setContent {
            FpaPageTheme {
                RepoDetailScreen(pkg = pkg, onBack = { finish() })
            }
        }
    }
}
