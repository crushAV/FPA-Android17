# FPA 5.2 界面说明：Miuix Compose + 液态玻璃悬浮底栏

- 基线：5.1（`7f505b8`，v5.1-android17）
- 版本：5.2（`versionCode 53`）
- 目标：Android 17（targetSdk 37，compileSdk 37.2）

## 结构

```
AppManager/src/main/java/
├── fun/fpa/MainActivity.kt          # 唯一 Activity：状态、Shizuku、扫描、权限、Intent 分发
└── fpa/ui/
    ├── MainScreen.kt                # 根布局：内容层 layerBackdrop + 悬浮 LiquidBottomBar
    ├── MainUiState.kt               # Compose 状态与回调集合
    ├── theme/FpaTheme.kt            # Miuix 主题控制器：浅色/深色/跟随系统 + Monet 动态配色
    ├── glass/                       # 移植自 AndroidLiquidGlass 的 Backdrop 底栏组件
    │   ├── LiquidBottomBar.kt       # 悬浮胶囊、拖动选择、模糊/折射/高光/阴影
    │   ├── LiquidBottomBarTab.kt
    │   ├── DampedDragAnimation.kt
    │   ├── InteractiveHighlight.kt
    │   └── DragGestureInspector.kt
    └── screens/
        ├── AppsScreen.kt            # 应用列表、搜索、添加与长按操作弹窗
        ├── ToolsScreen.kt           # 仓库、签名、多用户、权限、Shizuku
        ├── AppearanceScreen.kt      # 深浅色与 Monet 动态取色
        ├── AboutScreen.kt           # 关于、社区入口、开源许可「公告」
        └── MainDialogs.kt           # 权限 / 调试签名 / UserService 版本弹窗
```

## 液态玻璃底栏实现

- 依赖 `io.github.kyant0:backdrop:2.0.2` 与 `io.github.kyant0:shapes:1.2.1`（均来自 Kyant0/AndroidLiquidGlass，Apache-2.0 / MIT）。
- 根布局中内容层（背景 + 当前页面）通过 `Modifier.layerBackdrop(backdrop)` 录制为图形层；底栏使用同一 `backdrop` 调用 `drawBackdrop`，在胶囊形状内绘制 `vibrancy()` + `blur(8.dp)` + `lens(24.dp)`，因此列表与卡片滚到底栏下方时会被实时模糊、折射，并叠加高光与阴影。
- 选中指示器沿用 AndroidLiquidGlass 示例的联动效果：按下时胶囊放大、高光增强，拖动可跨 Tab 切换并带阻尼回弹；同时保留 clicked 选中与语义 Role.Tab。
- 底栏悬浮在 `WindowInsets.safeDrawing` 底部安全区之上，宽高 `fillMaxWidth` + `64.dp`，左右留 24dp 边距。

## Miuix Compose 使用

- 主题：`ThemeController` + `MiuixTheme`，`ThemeColorSpec.Spec2025` / `ThemePaletteStyle.TonalSpot`，Monet 模式使用 FPA 蓝 `#2F7BFF` 作为种子色。
- 组件：`SmallTopAppBar`、`TextField`、`Card`、`BasicComponent`、`Button`、`TextButton`、`Switch`、`WindowDialog`、`LinearProgressIndicator`、`Text`、`Icon` / `IconButton`。
- 弹窗统一使用 Miuix `WindowDialog`（添加应用、长按操作、权限提示、调试签名提示、UserService 版本、开源许可公告）。

## 关于页「公告」

与参考截图一致，在「关于 → 开放源代码 → 开源许可公告」中列出：

| 组件 | 协议 | 来源 |
| --- | --- | --- |
| Miuix | Apache License 2.0 | https://github.com/compose-miuix-ui/miuix |
| Backdrop (Android Liquid Glass) | Apache License 2.0 | https://github.com/Kyant0/AndroidLiquidGlass |
| Shapes | MIT License | https://github.com/Kyant0/AndroidLiquidGlass |

点击任一条目会在浏览器打开对应仓库。

## 构建注意

- Miuix 0.9.4 与 Backdrop 2.0.2 的 Kotlin 元数据版本为 2.4，AGP 9.5.2 内置的 Kotlin 2.2.10 无法读取，因此关闭内置 Kotlin 并应用外部 Kotlin 2.4.21 + Compose Compiler，同时关闭 AGP 9 的 `android.newDsl` 以兼容该插件组合。
- Compose 1.13 要求 compileSdk ≥ 37.1，Backdrop 2.0.2 要求 ≥ 37.2，因此 AppManager 单独把 compileSdk 设为 37.2（`minorApiLevel = 2`），CI 安装 `platforms;android-37.2`；targetSdk 仍为 37。
- 5.1 的所有缺陷修复均保留，未改动 core / hook / wrapper 模块的原有逻辑。
