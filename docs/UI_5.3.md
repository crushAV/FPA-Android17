# 界面架构（5.3）

5.3 不再把「外观」当成两档主题开关，而是拆成三层：**设置模型 → CompositionLocal 注入 → 页面**。任何新增的外观项只需要在模型里加一个字段，页面通过本地令牌读取，不必再逐页改数值。

## 一、设置模型：`fpa/ui/theme/UiSettings.kt`

```kotlin
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.System,          // System / Light / Dark
    val dynamicColor: Boolean = false,               // Monet 动态取色
    val accent: AccentPreset = AccentPreset.Fpa,     // 6 档强调色
    val glass: GlassIntensity = GlassIntensity.Standard,
    val density: DensityLevel = DensityLevel.Standard,
    val showTabLabels: Boolean = true,
    val hapticFeedback: Boolean = true
)
```

| 枚举 | 取值 | 作用 |
| --- | --- | --- |
| `ThemeMode` | System / Light / Dark | 决定 `isDarkTheme()` 的结果 |
| `AccentPreset` | Fpa（`#2F7BFF`）/ Violet / Teal / Green / Amber / Rose | 强调色；开启动态配色时同时充当 Monet 种子色 |
| `GlassIntensity` | Light / Standard / Strong | 各自带 `blurDp` / `lensDp` / `surfaceAlpha`，直接喂给底栏 |
| `DensityLevel` | Compact / Standard / Comfortable | 各自带 `gapDp` / `horizontalDp` / `listGapDp`，展开成 `UiSpacing` |

两个本地令牌：

```kotlin
val LocalAccentColor = staticCompositionLocalOf { AccentPreset.Fpa.color }
val LocalUiSpacing  = staticCompositionLocalOf { UiSpacing.from(DensityLevel.Standard) }
```

持久化由 `ThemePreferences` 负责，键名 `theme_mode` / `dynamic_color` 与 5.2 完全一致，另加 `accent_preset`、`glass_intensity`、`density_level`、`show_tab_labels`、`haptic_feedback`。所以从 5.2.x 升上来的用户不会丢设置，新键取默认值。

## 二、注入点：`MainScreen.kt`

```kotlin
val containerColor = colors.background.copy(alpha = themeSettings.glass.surfaceAlpha)
val spacing = remember(themeSettings.density) { UiSpacing.from(themeSettings.density) }
val accent = if (themeSettings.dynamicColor) colors.primary else themeSettings.accent.color

CompositionLocalProvider(
    LocalAccentColor provides accent,
    LocalUiSpacing provides spacing
) { /* 内容层 + 底栏 */ }
```

底栏拿到强度参数：

```kotlin
LiquidBottomBar(
    blurRadius = themeSettings.glass.blurDp.dp,
    lensRadius = themeSettings.glass.lensDp.dp,
    showLabels = themeSettings.showTabLabels,
    onTabSelected = selectTab
)
```

`selectTab` 里按设置发触感反馈（`HapticFeedbackType.TextHandleMove`），并把底栏高度在 64dp（带标签）/ 60dp（纯图标）之间切换。

## 三、组件层：`fpa/ui/components/CommonUi.kt`

| 组件 | 用途 |
| --- | --- |
| `SectionHeader` | 分组小标题 |
| `SettingsCard` | 统一圆角 + 内边距的卡片壳 |
| `ChoiceRow` | 单选项（左侧标题 + 右侧选中对勾，对勾用强调色） |
| `SwitchRow` | 开关行 |
| `SegmentedControl` | 分段选择（自绘 Row + weight + clip，不依赖未验证的 Miuix 分段控件） |
| `ColorSwatch` | 圆形色块，选中时描边加粗 |
| `AppearancePreview` | 外观页顶部预览：模拟列表 + 玻璃胶囊底栏，标签开关实时可见 |

`SegmentedControl` 特意手写而不用第三方控件，是因为 0.9.4 的分段控件签名无法在本地核对（本机没有 Android SDK / JDK 21），手写版本只依赖 Compose Foundation 的稳定原语。

## 四、玻璃底栏参数化

`LiquidBottomBar` 原来是写死的 `blur(8.dp)`、`lens(24.dp, 24.dp)`、`Capsule()`，现在三项都是参数：

```kotlin
@Composable
fun LiquidBottomBar(
    blurRadius: Dp = 8.dp,
    lensRadius: Dp = 24.dp,
    shape: Shape = Capsule(),
    ...
)
```

`drawBackdrop` 里的模糊与折射半径随之浮动，所以「玻璃强度」是渲染层的真实参数，不是换一层半透明底色。

## 五、已知取舍

- 未引入 `RoundedRectangle` 形状：`com.kyant.shapes` 里该类型的构造签名未能核对，胶囊以外的形状暂不开放
- 外观设置全部走 SharedPreferences，没有加 DataStore，避免再引一个新的序列化依赖
- 强调色只影响强调元素（图标 tint、选中态、标签、预览高亮），不改 Miuix 的主题色板，避免破坏组件自身的对比度
