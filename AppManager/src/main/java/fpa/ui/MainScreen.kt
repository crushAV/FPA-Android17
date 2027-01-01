package fpa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import fpa.ui.glass.LiquidBottomBar
import fpa.ui.glass.LiquidBottomTab
import fpa.ui.screens.AboutScreen
import fpa.ui.screens.AppearanceScreen
import fpa.ui.screens.AppsScreen
import fpa.ui.screens.ToolsScreen
import fpa.ui.theme.ThemeMode
import fpa.ui.theme.ThemeSettings
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.R

private val tabTitles = listOf("应用", "工具", "外观", "关于")
private val tabIcons = listOf(
    R.drawable.ic_tab_apps,
    R.drawable.ic_tab_tools,
    R.drawable.ic_tab_appearance,
    R.drawable.ic_tab_about
)

@Composable
fun MainScreen(state: MainUiState, themeSettings: ThemeSettings, actions: MainActions) {
    val backdrop = rememberLayerBackdrop()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val colors = MiuixTheme.colorScheme
    val isLightTheme = when (themeSettings.mode) {
        ThemeMode.System -> !isSystemInDarkTheme()
        ThemeMode.Light -> true
        ThemeMode.Dark -> false
    }
    val barContentColor = if (isLightTheme) Color(0xFF1B1B1B) else Color(0xFFF6F6F6)
    val containerColor = if (isLightTheme) Color(0xFFFAFAFA).copy(alpha = 0.55f) else Color(0xFF141414).copy(alpha = 0.55f)

    Box(modifier = Modifier.fillMaxSize()) {
        // 被底栏采样为背景的内容层：列表会滚到液态玻璃底下并实时模糊
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(colors.background)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                    )
            ) {
                when (selectedTab) {
                    0 -> AppsScreen(state = state, actions = actions)
                    1 -> ToolsScreen(state = state, actions = actions)
                    2 -> AppearanceScreen(settings = themeSettings, onUpdate = actions.updateTheme)
                    else -> AboutScreen(actions = actions)
                }
            }
        }

        LiquidBottomBar(
            selectedTabIndex = { selectedTab },
            onTabSelected = { selectedTab = it },
            backdrop = backdrop,
            tabsCount = tabTitles.size,
            isLightTheme = isLightTheme,
            accentColor = colors.primary,
            containerColor = containerColor,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                )
                .padding(horizontal = 24.dp, vertical = 10.dp)
                .fillMaxWidth()
                .height(64.dp)
        ) {
            tabTitles.forEachIndexed { index, title ->
                LiquidBottomTab(onClick = { selectedTab = index }) {
                    Icon(
                        painter = painterResource(tabIcons[index]),
                        contentDescription = title,
                        modifier = Modifier.size(22.dp),
                        tint = barContentColor
                    )
                    Text(
                        text = title,
                        style = MiuixTheme.textStyles.footnote2,
                        color = barContentColor
                    )
                }
            }
        }
    }
}
