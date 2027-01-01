package fpa.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import fpa.ui.theme.LocalAccentColor
import fpa.ui.theme.LocalUiSpacing
import fpa.ui.theme.ThemeSettings
import fpa.ui.theme.UiSpacing
import fpa.ui.theme.isDarkTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.R
import androidx.compose.ui.res.stringResource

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
    val haptics = LocalHapticFeedback.current
    val tabTitles = listOf(
        stringResource(R.string.tab_apps),
        stringResource(R.string.tab_tools),
        stringResource(R.string.tab_appearance),
        stringResource(R.string.tab_about)
    )

    val isLightTheme = !themeSettings.isDarkTheme(isSystemInDarkTheme())
    val accent = if (themeSettings.dynamicColor) colors.primary else themeSettings.accent.color
    // 底栏内容色：浅色主题用近黑，深色主题用近白，保证在玻璃表面上有足够对比
    val barContentColor = if (isLightTheme) Color(0xFF1B1B1B) else Color(0xFFF6F6F6)
    val containerColor = if (isLightTheme) {
        Color(0xFFFAFAFA).copy(alpha = themeSettings.glass.surfaceAlpha)
    } else {
        Color(0xFF141414).copy(alpha = themeSettings.glass.surfaceAlpha)
    }
    val spacing = remember(themeSettings.density) {
        with(themeSettings.density) {
            UiSpacing(gap = gapDp.dp, horizontal = horizontalDp.dp, listGap = listGapDp.dp)
        }
    }

    val selectTab: (Int) -> Unit = { index ->
        if (index != selectedTab) {
            selectedTab = index
            if (themeSettings.haptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    CompositionLocalProvider(LocalAccentColor provides accent, LocalUiSpacing provides spacing) {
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
                    AnimatedContent(
                        targetState = selectedTab,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            val forward = targetState > initialState
                            val enter = fadeIn(
                                animationSpec = tween(240, easing = FastOutSlowInEasing)
                            ) + slideInHorizontally(
                                animationSpec = tween(280, easing = FastOutSlowInEasing)
                            ) { width -> if (forward) width / 7 else -width / 7 }
                            val exit = fadeOut(
                                animationSpec = tween(180, easing = FastOutSlowInEasing)
                            ) + slideOutHorizontally(
                                animationSpec = tween(220, easing = FastOutSlowInEasing)
                            ) { width -> if (forward) -width / 10 else width / 10 }
                            enter togetherWith exit
                        },
                        label = "fpaTabContent"
                    ) { tab ->
                        when (tab) {
                            0 -> AppsScreen(state = state, actions = actions)
                            1 -> ToolsScreen(state = state, actions = actions)
                            2 -> AppearanceScreen(settings = themeSettings, onUpdate = actions.updateTheme)
                            else -> AboutScreen(actions = actions)
                        }
                    }
                }
            }

            LiquidBottomBar(
                selectedTabIndex = { selectedTab },
                onTabSelected = selectTab,
                backdrop = backdrop,
                tabsCount = tabTitles.size,
                isLightTheme = isLightTheme,
                accentColor = accent,
                containerColor = containerColor,
                blurRadius = themeSettings.glass.blurDp.dp,
                lensRadius = themeSettings.glass.lensDp.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                    )
                    .padding(horizontal = 24.dp, vertical = 10.dp)
                    .fillMaxWidth()
                    .height(if (themeSettings.showTabLabels) 64.dp else 60.dp)
            ) {
                tabTitles.forEachIndexed { index, title ->
                    LiquidBottomTab(onClick = { selectTab(index) }) {
                        Icon(
                            painter = painterResource(tabIcons[index]),
                            contentDescription = title,
                            modifier = Modifier.size(22.dp),
                            tint = barContentColor
                        )
                        if (themeSettings.showTabLabels) {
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
    }
}
