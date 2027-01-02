package fpa.ui.pages

import android.os.Bundle
import fpa.ui.FpaActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fpa.ui.theme.LocalUiSpacing
import fpa.ui.util.cachedAppIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import `fun`.fpa.R
import `fun`.fpa.patcher.Patcher_PrePatch
import `fun`.fpa.provider.IAppInfoProvider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.res.stringResource

private class PickAppRow(
    val app: IAppInfoProvider.AppInfo,
    val icon: ImageBitmap?
)

/** 应用选择页（原来的 AppSelectDialog）：选择已安装应用后直接进入 Patch 配置。 */
@Composable
fun AppPickerScreen(onBack: () -> Unit, onPick: (IAppInfoProvider.AppInfo) -> Unit) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    var rows by remember { mutableStateOf<List<PickAppRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        rows = withContext(Dispatchers.IO) {
            val list = ArrayList<PickAppRow>()
            try {
                val provider = IAppInfoProvider.checkAndGetProvider(context)
                for (app in provider.queryAllAppInfo()) {
                    list.add(
                        PickAppRow(
                            app = app,
                            icon = cachedAppIcon("${app.packageName}#${app.versionCode}") {
                                provider.getAppIconByPackageName(app.packageName)
                            }
                        )
                    )
                }
            } catch (t: Throwable) {
                // 读取应用列表失败时展示空列表
            }
            list
        }
        loading = false
    }

    val keyword = query.trim().lowercase()
    val filtered = if (keyword.isEmpty()) {
        rows
    } else {
        rows.filter {
            (it.app.name ?: "").lowercase().contains(keyword) ||
                it.app.packageName.lowercase().contains(keyword)
        }
    }

    FpaPage(
        title = stringResource(R.string.common_choose_app),
        subtitle = stringResource(R.string.app_picker_subtitle_format, filtered.size),
        onBack = onBack
    ) {
        TextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.horizontal, vertical = 4.dp),
            label = stringResource(R.string.search_app_hint),
            singleLine = true
        )
        if (loading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.horizontal, vertical = 4.dp)
            )
        }
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        if (filtered.isEmpty() && !loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = bottomInset + 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.empty_no_match),
                    style = MiuixTheme.textStyles.body2,
                    color = colors.onSurfaceVariantSummary
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.horizontal,
                    end = spacing.horizontal,
                    top = 6.dp,
                    bottom = bottomInset + 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.listGap)
            ) {
                items(items = filtered, key = { it.app.packageName }) { row ->
                    SimpleAppRow(
                        label = row.app.name ?: row.app.packageName,
                        packageName = row.app.packageName,
                        version = context.getString(
                            R.string.main_app_version_format,
                            row.app.versionName,
                            row.app.versionCode.toString()
                        ),
                        trailing = null,
                        icon = row.icon,
                        onClick = { onPick(row.app) }
                    )
                }
            }
        }
    }
}

/** 应用选择页宿主 Activity。 */
class AppPickerActivity : FpaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FpaPageTheme {
                AppPickerScreen(
                    onBack = { finish() },
                    onPick = { app ->
                        Patcher_PrePatch.doProcess(this, app.apkPath, app.splitPath, false)
                        finish()
                    }
                )
            }
        }
    }
}
