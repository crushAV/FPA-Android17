package fpa.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.R
import fpa.ui.MainActions
import fpa.ui.MainUiState

@Composable
fun ToolsScreen(state: MainUiState, actions: MainActions) {
    val colors = MiuixTheme.colorScheme
    val spacing = LocalUiSpacing.current
    val accent = LocalAccentColor.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(modifier = Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = "工具",
            subtitle = "模块仓库、签名管理与系统服务",
            color = Color.Transparent,
            defaultWindowInsetsPadding = false
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = spacing.horizontal, end = spacing.horizontal, top = 6.dp, bottom = bottomInset + 112.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.gap)
        ) {
            Text(
                text = "模块与扩展",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 12.dp)
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "模块仓库",
                    summary = "浏览、筛选并安装可用的 Xposed 模块",
                    startAction = {
                        ToolIcon(painter = R.drawable.icon_repo)
                    },
                    onClick = actions.openRepo
                )
                BasicComponent(
                    title = "签名管理",
                    summary = "管理自定义过签证书与重打包签名",
                    startAction = {
                        ToolIcon(painter = R.drawable.icon_signature)
                    },
                    onClick = actions.openSignatures
                )
                BasicComponent(
                    title = "多用户管理",
                    summary = if (state.userManageAvailable) "管理其他用户下的模块与已修改应用" else "仅主用户且 Shizuku 服务可用时可用",
                    startAction = {
                        ToolIcon(painter = R.drawable.icon_user_manage)
                    },
                    enabled = state.userManageAvailable,
                    onClick = actions.openUsers
                )
            }

            Text(
                text = "系统与服务",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 12.dp)
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "所有文件访问权限",
                    summary = if (state.allFilesGranted) "已授权，可以读取并同步已 Patch 应用的模块作用域" else "未授权，点击前往系统设置授予访问权限",
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_folder)
                    },
                    onClick = actions.onOpenAllFilesSettings
                )
                BasicComponent(
                    title = "Shizuku 服务",
                    summary = when {
                        !state.shizukuEnabled -> "未检测到 Shizuku，点击查看说明"
                        !state.shizukuGranted -> "尚未授权，点击申请 Shizuku 权限"
                        state.shizukuConnected -> "已连接，点击查看 UserService 版本或重启服务"
                        else -> "已授权，正在尝试连接 UserService"
                    },
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_shield)
                    },
                    onClick = actions.onShizukuClick
                )
                BasicComponent(
                    title = "运行日志在哪里？",
                    summary = "在「应用」页长按任意应用，即可查看运行日志或执行 DexOpt",
                    startAction = {
                        ToolIcon(painter = R.drawable.ic_tab_about)
                    },
                    onClick = actions.openLogsHint
                )
            }
        }
    }
}

@Composable
private fun ToolIcon(painter: Int) {
    Icon(
        painter = painterResource(painter),
        contentDescription = null,
        modifier = Modifier.padding(end = 12.dp, top = 2.dp).size(24.dp),
        tint = MiuixTheme.colorScheme.primary
    )
}
