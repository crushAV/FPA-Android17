package fpa.ui.pages

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import `fun`.fpa.MainActivity
import `fun`.fpa.R
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.utils.ConfigUtils
import fpa.ui.FpaActivity

/** Patch 配置页宿主（Compose 重写，替代原来的 XML 版 AppPatchConfigActivity）。 */
class AppPatchConfigActivity : FpaActivity() {

    companion object {
        private const val EXTRA_SOURCE_APK_PATH = "source_apk_path"
        private const val EXTRA_SPLIT_APK_PATHS = "split_apk_paths"
        private const val EXTRA_HOOK_CORE = "hook_core"
        private const val EXTRA_BYPASS_SIGN_TYPE = "bypass_sign_type"
        private const val EXTRA_INJECT_FILE_PROVIDER = "inject_file_provider"
        private const val EXTRA_USE_DYNAMIC_LOADER = "use_dynamic_loader"
        private const val EXTRA_EXTRA_APP_APK_PATH = "extra_app_apk_path"
        private const val EXTRA_BYPASS_SIGN_ENGINE = "bypass_sign_engine"
        private const val EXTRA_STANDALONE = "standalone"
        private const val EXTRA_EMBEDDED = "embedded_modules"
        private const val EMBEDDED_SEPARATOR = "\u0001"

        /** 创建 Patch 配置页 Intent（被 Patcher_PrePatch 调用）。 */
        @JvmStatic
        fun createIntent(context: Context, config: PatchConfig): Intent {
            val intent = Intent(context, AppPatchConfigActivity::class.java)
            intent.putExtra(EXTRA_SOURCE_APK_PATH, config.sourceApkPath)
            if (config.splitApkPaths != null) {
                intent.putStringArrayListExtra(EXTRA_SPLIT_APK_PATHS, ArrayList(config.splitApkPaths))
            }
            intent.putExtra(EXTRA_HOOK_CORE, PatchConfig.normalizeHookCore(config.hook_core))
            val engine = PatchConfig.normalizeBypassEngine(config.bypass_sign_engine)
            intent.putExtra(EXTRA_BYPASS_SIGN_ENGINE, engine)
            intent.putExtra(
                EXTRA_BYPASS_SIGN_TYPE,
                PatchConfig.normalizeBypassSignType(engine, config.bypass_sign_type)
            )
            intent.putExtra(EXTRA_INJECT_FILE_PROVIDER, config.inject_file_provider)
            intent.putExtra(EXTRA_USE_DYNAMIC_LOADER, config.useDynamicLoader)
            intent.putExtra(EXTRA_EXTRA_APP_APK_PATH, config.extra_app_apk_path)
            // 重新 Patch 时把上次的独立模式状态带回来
            intent.putExtra(EXTRA_STANDALONE, config.standalone)
            val embedded = config.embeddedModules
            if (embedded != null && embedded.isNotEmpty()) {
                val items = ArrayList<String>()
                for (module in embedded) {
                    if (module == null || module.packageName.isNullOrEmpty() || module.apkPath.isNullOrEmpty()) continue
                    items.add("${module.packageName}$EMBEDDED_SEPARATOR${module.apkPath}$EMBEDDED_SEPARATOR${module.apiLevel}")
                }
                intent.putStringArrayListExtra(EXTRA_EMBEDDED, items)
            }
            return intent
        }

        private fun readPatchConfig(intent: Intent): PatchConfig {
            val config = PatchConfig()
            config.sourceApkPath = intent.getStringExtra(EXTRA_SOURCE_APK_PATH)
            config.splitApkPaths = intent.getStringArrayListExtra(EXTRA_SPLIT_APK_PATHS)
            config.hook_core = PatchConfig.normalizeHookCore(
                intent.getIntExtra(EXTRA_HOOK_CORE, PatchConfig.HOOK_CORE_LSPLANT)
            )
            config.bypass_sign_engine = PatchConfig.normalizeBypassEngine(
                intent.getIntExtra(
                    EXTRA_BYPASS_SIGN_ENGINE,
                    ConfigUtils.readInt("bypassSignEngine", PatchConfig.BYPASS_ENGINE_FPA)
                )
            )
            config.bypass_sign_type = PatchConfig.coerceBypassType(
                config.bypass_sign_engine,
                intent.getIntExtra(EXTRA_BYPASS_SIGN_TYPE, 1)
            )
            config.inject_file_provider = intent.getBooleanExtra(EXTRA_INJECT_FILE_PROVIDER, false)
            config.useDynamicLoader = intent.getBooleanExtra(EXTRA_USE_DYNAMIC_LOADER, false)
            config.extra_app_apk_path = intent.getStringExtra(EXTRA_EXTRA_APP_APK_PATH)
            config.standalone = intent.getBooleanExtra(EXTRA_STANDALONE, false)
            val embeddedItems = intent.getStringArrayListExtra(EXTRA_EMBEDDED)
            if (!embeddedItems.isNullOrEmpty()) {
                config.embeddedModules.clear()
                for (item in embeddedItems) {
                    val parts = item.split(EMBEDDED_SEPARATOR, limit = 3)
                    if (parts.size < 3) continue
                    val pkg = parts[0]
                    val apkPath = parts[1]
                    val apiLevel = parts[2].toIntOrNull() ?: 100
                    if (pkg.isNotEmpty() && apkPath.isNotEmpty()) {
                        config.embeddedModules.add(PatchConfig.EmbeddedModule(pkg, apkPath, apiLevel))
                    }
                }
            }
            return config
        }
    }

    private var resumeTick by mutableStateOf(0)
    private var firstResume = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val patchConfig = readPatchConfig(intent)
        if (patchConfig.sourceApkPath.isNullOrEmpty()) {
            Toast.makeText(this, R.string.patch_config_missing, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        setContent {
            FpaPageTheme {
                PatchConfigScreen(
                    config = patchConfig,
                    resumeTick = resumeTick,
                    onBack = { finish() },
                    onPatched = {
                        setResult(RESULT_OK)
                        MainActivity.callOnAppListChanged()
                        finish()
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (firstResume) {
            firstResume = false
        } else {
            resumeTick++
        }
    }
}
