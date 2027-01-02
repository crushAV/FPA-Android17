package fpa.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fpa.ui.anim.FpaMotion
import fpa.ui.anim.fpaTween
import fpa.ui.theme.ThemeSettings
import fpa.ui.theme.isDarkTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import `fun`.fpa.BuildConfig
import `fun`.fpa.R

/**
 * 液态玻璃品牌启动页的宿主：只保留 Compose 启动页作为可见启动页，
 * 系统启动画面用同色无图标衔接；总停留/淡出时间约 850ms。
 *
 * 只覆盖在 MainScreen 之上，不阻塞 Activity 的初始化逻辑。
 */
@Composable
fun FpaSplashHost(state: MainUiState, settings: ThemeSettings) {
    // 旋转/分屏/切换语言/清数据等 Activity 重建不应重播启动页；只有真正冷启动时 visible 初始为 true。
    var visible by rememberSaveable { mutableStateOf(true) }
    // MainUiState 已是不可变快照，LaunchedEffect(Unit) 中需读取最新 loading，避免捕获初始值而固定等满 610ms。
    val loading by rememberUpdatedState(state.loading)
    LaunchedEffect(Unit) {
        if (!visible) return@LaunchedEffect
        // 总时长约 850ms：淡出前停留约 610ms（期间最多等首屏数据到 610ms），淡出 240ms
        var waited = 0L
        while (loading && waited < 610L) {
            delay(32)
            waited += 32
        }
        if (waited < 610L) delay(610L - waited)
        visible = false
    }
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(animationSpec = fpaTween(FpaMotion.SPLASH_EXIT))
    ) {
        SplashContent(settings = settings)
    }
}

@Composable
private fun SplashContent(settings: ThemeSettings) {
    val isLight = !settings.isDarkTheme(isSystemInDarkTheme())
    val accent = if (settings.dynamicColor) MiuixTheme.colorScheme.primary else settings.accentColor
    val onSurface = if (isLight) Color(0xFF12161C) else Color(0xFFF4F6FA)
    val onSurfaceVariant = if (isLight) Color(0xFF5A6472) else Color(0xFF9AA4B2)
    val bgTop = if (isLight) Color(0xFFF7F9FC) else Color(0xFF0A0C10)
    val bgBottom = if (isLight) Color(0xFFEAEFF8) else Color(0xFF121826)
    val haloA = accent.copy(alpha = if (isLight) 0.30f else 0.42f)
    val haloB = if (isLight) Color(0xFF7DD3FC).copy(alpha = 0.40f) else Color(0xFF38BDF8).copy(alpha = 0.30f)
    val glassSurface = if (isLight) Color.White.copy(alpha = 0.58f) else Color.White.copy(alpha = 0.08f)
    val glassBorder = if (isLight) Color.White.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.20f)

    val scale = remember { Animatable(0.86f) }
    val alpha = remember { Animatable(0f) }
    val rise = remember { Animatable(14f) }

    LaunchedEffect(Unit) {
        coroutineScope {
            launch {
                scale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
            launch {
                alpha.animateTo(1f, animationSpec = fpaTween(FpaMotion.SPLASH_ALPHA))
            }
            launch {
                rise.animateTo(0f, animationSpec = fpaTween(FpaMotion.SPLASH_RISE))
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
            // 启动页期间吞掉点击，避免误触底下还不可见的首页
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        // 两团柔光，营造液态玻璃背后的彩色散射
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = (-90).dp, y = 70.dp)
                .size(300.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(haloA, Color.Transparent)))
                .blur(64.dp)
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 70.dp, y = (-80).dp)
                .size(280.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(haloB, Color.Transparent)))
                .blur(64.dp)
        )

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    this.alpha = alpha.value
                    translationY = rise.value
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(108.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .background(glassSurface)
                    .border(1.dp, glassBorder, RoundedCornerShape(32.dp)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(R.drawable.app_icon),
                    contentDescription = null,
                    modifier = Modifier
                        .size(74.dp)
                        .clip(RoundedCornerShape(20.dp))
                )
            }
            Spacer(Modifier.height(26.dp))
            Text(
                text = "FPA",
                style = MiuixTheme.textStyles.title1,
                color = onSurface,
                letterSpacing = 6.sp
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.splash_tagline),
                style = MiuixTheme.textStyles.body2,
                color = onSurfaceVariant,
                letterSpacing = 1.sp,
                textAlign = TextAlign.Center
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .graphicsLayer { this.alpha = alpha.value }
                .offset(y = (-54).dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LinearProgressIndicator(modifier = Modifier.width(132.dp))
            Text(
                text = stringResource(R.string.splash_loading),
                style = MiuixTheme.textStyles.footnote2,
                color = onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.splash_version_format, BuildConfig.VERSION_NAME),
                style = MiuixTheme.textStyles.footnote2,
                color = onSurfaceVariant.copy(alpha = 0.72f)
            )
        }
    }
}
