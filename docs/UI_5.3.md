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

## 五、二级页面 Compose 化（全局 UI 架构）

5.3 之前只有主界面是 Compose，仓库、Patch 配置、签名、多用户、日志等仍是 XML + Material3。本轮把剩余页面全部搬到同一套架构：

| 旧实现 | 新实现 |
| --- | --- |
| `fun/fpa/repo/RepoAct.java`（XML） | `fpa/ui/pages/RepoListScreen.kt` + `RepoAct.kt`（Compose 宿主） |
| `fun/fpa/repo/RepoItemAct.java`（XML + WebView） | `RepoDetailScreen.kt` + `RepoItemAct.kt` |
| `fun/fpa/patcher/AppPatchConfigActivity.java`（XML） | `PatchConfigScreen.kt` + `AppPatchConfigActivity.kt` |
| `fun/fpa/patcher/AppPatchDialog.java`（全屏 Dialog） | 并入 `PatchConfigScreen.kt` 的进度浮层 |
| `fun/fpa/user/UserManagementActivity.java`（XML） | `fpa/ui/pages/UserManageScreen.kt` + `UserManagementActivity` |
| `fun/fpa/log/LogViewerActivity.java` + `LogViewerAdapter` | 同包 `fun/fpa/log/LogViewerActivity.kt`（Compose） |
| `fun/fpa/SignatureEditDialog.java` | `fpa/ui/pages/SignatureScreen.kt` + `SignatureActivity` |
| `fun/fpa/patcher/AppSelectDialog.java` | `fpa/ui/pages/AppPickerActivity.kt` |
| `fun/fpa/scope/ModuleScopeDialog.java` | `fpa/ui/pages/ModuleScopeScreen.kt` + `ModuleScopeActivity` |

共用的骨架在 `fpa/ui/pages/PageScaffold.kt`：

- `FpaPageTheme { }`：二级页的主题宿主，读取 `ThemePreferences` → `FpaTheme` → 注入 `LocalAccentColor` / `LocalUiSpacing`，并在最上层放 `FpaLoadingOverlay`
- `FpaPage(title, subtitle, onBack) { }`：统一的返回栏 + 内容区，自动吃 `safeDrawing` 的顶部与左右窗口内边距
- `FpaSheet(title, subtitle, onClose) { }`：全屏二级浮层（选择器、进度层等），`BackHandler` 接管返回键
- `FpaMessageDialog` / `FpaActionListDialog`：基于 Miuix `WindowDialog` 的提示与动作列表弹窗
- `FpaLoading` / `FpaLoadingOverlay`：全局加载状态（`show` / `setText` / `hide`，`@JvmStatic` 供 `Async.java` 调用）

`Async.runLoading` 改为调用 `FpaLoading`，原来的 `ProgressDialog` 全部下线；`MainActivity` 的根 `Box` 与 `FpaPageTheme` 都挂载 `FpaLoadingOverlay`，所以旧 Java/Async 调用方无需改动就能拿到新的遮罩。

### 关于页作者区修正

- 上游作者：`wxichen` → <https://github.com/wxichen/FPA-Android17>
- `AuthorEntry` 新增 `qq` 字段：𝓕𝓵𝓾𝓽𝓽𝓮𝓻 条目改为 `qq = "180132763"`，走 `MainActions.openQq` → `MainActivity.openQqNumber(qq)`：依次尝试 `mqqapi://card/show_pslcard?...&uin=<qq>&card_type=person`、`mqqwpa://im/chat?...&uin=<qq>`、`https://wpa.qq.com/msgrd?v=3&uin=<qq>`，不再被 `openLink` 里的 `qq.com → openQqGroup()` 误判成群链接

## 6. 5.3.1 补充

- **二级页玻璃顶栏**：`PageScaffold.kt` 新增 `val PageTopBarHeight = 56.dp`；`FpaPage` / `FpaSheet` 的内容层挂 `Modifier.layerBackdrop(backdrop)`，`PageTopBar` 用 `Modifier.drawBackdrop(shape = { RectangleShape }, effects = { vibrancy(); blur(glass.blurDp.toPx()) }, onDrawSurface = { drawRect(surface.copy(alpha = glass.surfaceAlpha)) })` 绘制，效果与首页 `LiquidBottomBar` 同源。`LocalGlassStyle`（`fpa/ui/theme/UiSettings.kt`）由 `FpaPageTheme` 按当前 `GlassIntensity` 与深浅色注入
- **文案国际化**：所有 Compose 页面的中文文案都改为 `stringResource(R.string.xxx)`（少数非 Composable 上下文用 `context.getString`），`values/strings.xml` 与 `values-en/strings.xml` 键一一对应；`UiSettings` 的 `ThemeMode` / `AccentPreset` / `GlassIntensity` / `DensityLevel` 只保存 `labelRes` / `summaryRes`，`label` / `summary` 是 `@Composable get()`，不能在非 Composable 代码里读取
- **Patch 配置页拆分**（原 `PatchConfigScreen.kt` 1200+ 行）：
    - `PatchConfigModels.kt`：`PatchStage`、`ModuleChoice`、`clampSignIndex`、`hookCoreLabelRes` / `engineNameRes` / `engineHintRes` / `engineLevels`、`extractProgressMessage`
    - `PatchConfigActions.kt`：`removePatchCache`、`doInstall`、`doUninstall`、`copyPatchToDownload`
    - `PatchConfigComponents.kt`：`SettingsSectionCard`、`ValueRow`、`StageCard`
    - `PatchConfigSections.kt`：`HookCoreSection`、`BypassSection`、`SigningSection`、`AdvancedSection`、`StandaloneSection`、`SignPickerSheet`、`EmbedModulesSheet`、`PatchProgressSheet`
    - `PatchConfigScreen.kt`：只保留状态、`runPatch` / `beginPatch` 流程与弹窗编排
- **协程化**：`AppPickerActivity`、`ModuleScopeScreen`、`PatchConfigScreen`、`RepoDetailScreen`、`RepoListScreen` 里 7 处 `Thread {}` + `Handler(Looper.getMainLooper()).post` 改为 `LaunchedEffect` / `rememberCoroutineScope` + `withContext(Dispatchers.IO)`，回调经 `Dispatchers.Main.immediate` 回到主线程
- **Activity 归位**：`LogViewerActivity`、`RepoAct`、`RepoItemAct`、`AppPatchConfigActivity` 移入 `fpa.ui.pages` 包（`AndroidManifest` 中改为全限定名 `fpa.ui.pages.*`），`Patcher_PrePatch` 增加 `import fpa.ui.pages.AppPatchConfigActivity`

## 7. 5.4 补充

- **启动页**：`fpa/ui/SplashScreen.kt` 提供 `FpaSplashHost(state, settings)` / `SplashContent`，由 `MainActivity` 在根 `Box` 最上层挂载；首屏数据就绪后 `AnimatedVisibility(fadeOut(360ms))` 淡出。系统 Splash 由 `Theme.FPA` 的 `windowSplashScreenBackground` / `windowSplashScreenAnimatedIcon` 指定，底色为 `fpa_splash_background`（浅色 `#F7F9FC`、深色 `#0A0C10`，见 `values-night/colors.xml`）
- **关于页作者与社区图标**：`AuthorEntry.avatar` 保存 drawable 资源 id（`ic_author_wxichen`、`ic_author_flutter`），社区行 `startAction` 改用 `ic_group_telegram` / `ic_group_qq`；作者行右侧 `ActionChip` 分别绑定 `actions.openLink` 与 `actions.openQq`
- **NPatch SeccompV**：`core/core/src/main/cpp/seccomp_redirect_np.cpp`（移植自 NPatch `seccompv.cpp`，`624973e3`）由 `NativeCalls.enable_io_redirect_seccomp_np` 调用，`NpSignBypass` 第 4 档优先使用，失败回退 `enable_io_redirect_np`
- **XPatch io_redirect**：`np_io_redirect.cpp` 增加 `openat2` hook 与 `/proc/self/maps` / `smaps` 的 memfd 过滤；`enable_io_redirect_dobby` 返回 `boolean`，由 `XpSignBypass` 2 档、`LevelTwoSignBypass` 与 `NpSignBypass` 非 seccomp 档共同使用
- **checkSignatures 伪装**：`PMSignBypass.hookCheckSignatures()` 覆盖 `ApplicationPackageManager.checkSignatures(String, String)` 与 `(int, int)` 两个重载
