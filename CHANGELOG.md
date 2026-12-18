# Changelog

本分支的变更记录，版本号沿用 `AppManager/build.gradle` 中的 `versionName`。

## [6.1] - 2026-12-19

界面切到 HyperOS 风格的 **Miuix** 组件库，补齐依赖注入与「外观与主题」，并把列表交互打磨到丝滑。

### 技术栈

- **Jetpack Compose**：`compose-bom 2025.09.00`，主页 `MainComposeActivity` 声明式渲染
- **Miuix**：`top.yukonga.miuix.kmp:miuix-ui-android:0.9.1`（注意：0.9.2+ 用 Kotlin 2.4+ 编译，本项目 AGP 9 内置 KGP 2.2.10 读不了其元数据，暂锁 0.9.1）
- **Hilt 2.61 + KSP**：`@HiltAndroidApp`（`FpaApplication` 继承 `FPAApp` 保留静态初始化）、`@AndroidEntryPoint`（`MainComposeActivity`）、`@HiltViewModel`（`AppListViewModel` / `ThemeViewModel`）、`@Singleton`（`AppRepository` / `ThemeRepository`）
- **MVVM**：ViewModel 持有 `StateFlow`，Composable 只做渲染与事件回调
- 「更多」「添加应用」「外观与主题」「应用操作」统一用 Miuix `WindowDialog` + `Card` + `BasicComponent`

### 外观与主题

- 新增「外观与主题」：**主题模式**（跟随系统 / 浅色 / 深色）+ **Monet 动态取色**（Android 12+ 跟随系统壁纸）
- `ThemeController(ColorSchemeMode.System/Light/Dark/MonetSystem/MonetLight/MonetDark)` 驱动整套 Miuix 配色
- 设置持久化到 `SharedPreferences(fpa_ui_settings)`，启动即在 `FpaApplication.onCreate` 同步 `AppCompatDelegate.setDefaultNightMode`，旧 XML 页面一并跟随

### 流畅度与细节

- 列表稳定 `key = packageName` + `contentType`，`Modifier.animateItem` 用弹簧曲线做增删/移动过渡
- 修复首次进入 `init` 与 `onResume` 并发触发两次全量扫描：`refresh()` 按 `loading` 直接合并
- 顶部标题带版本：`v6.1 · Android 17 · N 个应用`
- Shizuku 已安装未授权时在搜索框下方显示提示条，说明扫描慢的原因
- 图标在仓库层一次性解码为 `ImageBitmap`，滚动不碰 PackageManager；`enableEdgeToEdge()` 适配 Android 17 强制边到边

## [6.0] - 2026-12-12

管理器主界面改用 Kotlin + Jetpack Compose + Material 3 + Hilt + MVVM 重写，并适配 Android 17。

### 技术栈

- **Kotlin**：`AppManager` 引入 Kotlin 源集（AGP 9 内置 KGP 2.2.10），新界面全部 Kotlin
- **Jetpack Compose**：`compose-bom 2025.09.00`，声明式 UI，新主页 `MainComposeActivity`
- **Material 3**：`FpaTheme` 提供亮/暗与动态取色（Android 12+），列表用 `ListItem` + `Surface` 圆角卡片
- **依赖注入**：Hilt 2.61 + KSP，`@HiltAndroidApp` 挂在 `FpaApplication`（继承 `FPAApp`，保留原有静态初始化），`AppRepository` / `ThemeRepository` 为 `@Singleton`，ViewModel 用 `@HiltViewModel` + `@AndroidEntryPoint` 现成注入
- **MVVM**：`AppListViewModel` 持 `StateFlow<HomeUiState>`，`ThemeViewModel` 持主题设置，`AppRepository` 走 `Dispatchers.IO` 扫描，界面只渲染

### 外观与主题

- 主界面右上角「更多」新增 **外观与主题**：主题模式（跟随系统 / 浅色 / 深色）+ **Monet 动态取色**开关（Android 12+ 跟随系统壁纸，取不到时回落品牌青绿色板）
- 设置持久化在 `SharedPreferences`（`fpa_ui_settings`），启动即同步：Compose 页面按 `ThemeMode` 决定明暗，旧 XML 页面通过 `AppCompatDelegate.setDefaultNightMode` 跟随同一模式
- 主题切换不重建 Activity（`configChanges` 已含 `uiMode`），列表与顶部栏立即换色

### 界面变化

- 顶部 `TopAppBar`：版本与已 Patch 数量、刷新、更多菜单（模块仓库 / 多用户 / 外观与主题 / 签名 / 关于）
- 搜索框按应用名或包名即时过滤，`derivedStateOf` 缓存过滤结果
- 列表 `LazyColumn` 使用 `packageName` 作稳定 key，图标在仓库层转成 `ImageBitmap`，滚动不重复解码
- 点击列表项进模块作用域设置；长按弹出底部操作表：DexOpt / 查看日志 / 重新 Patch
- 右下角扩展 FAB「添加应用」→ 底部弹层选择已安装应用或本地 APK

### 适配与流畅度

- `enableEdgeToEdge()` + `Scaffold` 内边距，适配 Android 17 强制边到边显示
- `configChanges` 覆盖方向/尺寸/主题变化，避免旋转重建丢状态
- 列表项固定高度、单行溢出省略，无嵌套可滚动容器，长列表滑动不掉帧
- 下拉刷新（`PullToRefreshBox`）+ 列表项增删/过滤动画（`Modifier.animateItem()`），交互反馈接近原生

### 兼容处理

- Hilt 2.57 及更早版本在 AGP 9 上直接报 `Android BaseExtension not found`；2.61 可正常应用插件，`AppManager` 里 Kotlin + Java 混合源也能被 KSP 解析
- KSP 生成目录会走 `kotlin.sourceSets`，AGP 9 内置 Kotlin 默认禁止，`gradle.properties` 通过 `android.disallowKotlinSourceSets=false` 放行
- 旧 `MainActivity` 与其余页面（Patch 配置、日志、用户、仓库）暂保留 Java 实现，作为过渡入口

## [5.0] - 2026-12-06

修 Android 14+ 禁止从可写目录加载 dex，导致独立模式内置模块 `load module failed`。

### 根因

```
java.lang.SecurityException: Writable dex file
'/data/user/0/<pkg>/files/fpa_modules/<module>.apk' is not allowed.
    at dalvik.system.DexPathList.loadDexFile
    at dalvik.system.PathClassLoader.<init>
```

内置模块解包在应用私有 `files/` 目录，属可写路径，Android 14 起 `PathClassLoader` 不再允许直接以它为 dexPath；4.9 及以前一直在这里抛异常，表现为模块「加载了但没生效」。

### 修复

- `ModuleClassLoader` 改为继承 `InMemoryDexClassLoader`，模块 `classes*.dex` 直接读成字节走内存加载，彻底绕开路径可写性校验
- 资源与 `lib/<abi>/` 原生库仍从模块 APK 读取（`getResourceAsStream` / `findLibrary` 保留）
- wrapper dex 依旧放在父加载器，避免与模块同名入口类抢占

> 更正：`InMemoryDexClassLoader` 是 final 类无法继承，实际发布版改为解包后 `Os.chmod(path, 0444)` 把模块 APK 置为只读，再交给 `PathClassLoader`。

## [4.10] - 2026-12-06

独立模式内置模块的完整修复，改由 CI 构建并发版（打 tag 即出包，不再本地构建）。

- **根因**：签名绕过的 IO 重定向开启后，按 `selfApk` 路径打开读到的是原始 APK，`fpa/modules.json` 和模块 APK 都取不到，内置模块静默变成 0 个。改为在 `loadNativeBypass()` 之前预解包到 `files/fpa_modules/` 并缓存结果，运行期只认缓存
- 运行时以模块 APK 自身形态决定用哪套 wrapper：存在 `META-INF/xposed/java_init.list` 就按新式模块处理，只有 `assets/xposed_init` 才走 API 89
- 模块声明的 API 等级没有对应 wrapper 时退到当前可用的最高等级，不再直接加载失败
- 模块 classloader 的原生库搜索路径按 `Build.SUPPORTED_ABIS` 生成，不再写死 `arm64-v8a`
- 「选择内置模块」列表能识别只有 `java_init.list`、没有 `module.prop` 的新式模块

## [4.9] - 2026-12-06

修独立模式下内置模块不生效，以及 CI 打包步骤报错退出。

### 内置模块

- 运行时以模块 APK 自身形态决定用哪套 wrapper：存在 `META-INF/xposed/java_init.list` 就按新式模块处理，只有 `assets/xposed_init` 才走 API 89；打包时记录的 `useApiLevel` 只在形态无法判断时兜底
- 修模块声明的 API 等级没有对应 wrapper 时直接加载失败的问题，退到当前可用的最高等级
- 模块 classloader 的原生库搜索路径按 `Build.SUPPORTED_ABIS` 生成，不再写死 `arm64-v8a`
- 「选择内置模块」列表能识别只有 `java_init.list`、没有 `module.prop` 的新式模块

### 构建

- CI `Verify APK` 步骤改用 step 内局部变量 `APK_SHA`，修 `sha256sum | tee ""` 报 `No such file or directory` 导致构建失败

## [4.8] - 2026-12-06

修复独立模式仍在 native 层强制校验 FPA 管理器签名，导致补丁应用启动即被 seccomp 杀进程、反复黑屏重启的问题。

### 根因修复

- `core.so` 的 `JNI_OnLoad()` 会查询 `fun.fpa` 签名，失败时调用 `crashWithSignatureVerifyCode()`；该校验发生在日志中的三次 `deopt` 之后，因此运行日志只停在 `deopt`
- 独立模式现在直接跳过管理器签名校验并正常注册 native 方法；非独立模式仍保留原校验
- 启动链补充配置、Hook Core、pre-deopt、`core.so` 加载阶段日志，后续能直接看出中断位置

## [4.7] - 2026-12-06

修独立模式仍然依赖 FPA 管理器、换机黑屏进不去的问题。

### 独立模式真正脱离管理器

- 运行期启动不再尝试连接 `fun.fpa` 的 `FrameworkBridge` ContentProvider（`RemoteAccessBridge.initialize` 在独立模式下直接跳过）
- 不再读取管理器写的外部作用域文件（`refreshScopeModulePaths` 在独立模式下跳过）
- 补丁时独立模式不再往目标清单塞 `<queries><package name="fun.fpa"/>`，产物不会暴露框架关系

### 黑屏兜底

- `AppStubLoader.load()` 失败原本抛 `ExceptionInInitializerError`，会把 Application 创建直接打死 → 黑屏；改为记日志后降级启动，补丁不生效但应用能正常打开，日志写到 `/sdcard/Android/media/<包名>/.logs/_framework/logs.log`

## [4.6] - 2026-12-06

Patch 配置新增「独立模式」与「内置模块」。

### 独立模式（不依赖 FPA 管理器）

- 补丁页新增开关：开启后补丁应用不再读取管理器的外部作用域文件（`/sdcard/Android/media/<包名>/*.scope`），运行期直接用包内配置
- 不选任何模块也能生成补丁，生成的就是「无模块、可独立运行」的补丁包
- `fpa/config.json` 新增 `standalone` 字段，运行期由 `AppEnv.standalone` 承载

### 内置模块

- 新增「选择内置模块」按钮 + 摘要行（默认文案「未选择内置模块」），多选列出设备上已安装的 Xposed 模块
- 选中的模块在补丁时写进产物：`fpa/modules/<包名>.apk` + 清单 `fpa/modules.json`
- 运行期新增 `EmbeddedModuleProvider`：从补丁包自身解包模块到 `files/fpa_modules/` 再交给 `ModuleLoader`，dex 不从 zip 里直接加载
- 模块加载优先级：包内内置模块 → 管理器作用域（独立模式下不回落到管理器）

### 顺带修的 bug

- `RemoteModuleProvider.getModules()` 的 catch 分支会再次调用同一个可能抛异常的方法，异常会直穿到上层；改为记日志后返回空列表
- 模块选择改成后台线程一次性扫描，避免在 UI 线程反复打开 APK 解析 `module.prop`

## [4.5] - 2026-12-06

修复 CI 产物不可安装的问题，并把构建流程提速。

### 构建与发布

- `build.yml` 由 `packageFpaReleaseUnsigned` 改为 `packageFpaRelease`：此前只产出未签名 APK，下载后安装会报「解析失败 / 未签名」，现在直接用仓库内官方证书签名，产物可安装、可覆盖官方版本
- 新增 `gradle/builtin-signatures/fpa_app_signing.p12`（PKCS12，alias `fpa` / 口令 `12345678`，证书 `cbb0937e…`），`.gitignore` 增加 `!gradle/builtin-signatures/*.p12`
- `Verify APK` 改为硬校验：16KB 对齐、`apksigner verify`、证书指纹必须为 `cbb0937e…`、assets 内两个内置签名齐全
- 只产一个 release 包（去掉 debug 变体），artifact 名 `FPA-release-signed-apk`
- 加速：`org.gradle.parallel` / `org.gradle.caching` 开启，CI 增加 Gradle、Android SDK、CMake 三层缓存与并发取消同分支旧构建；单次构建由 5m09s 降到 3m20s

## [4.4] - 2026-12-06

把内置签名换成官方材料，并让 APK 用官方证书签名。

### 内置签名

- `gradle/builtin-signatures/` 新增两个随包分发的签名（`.gitignore` 已显式放行 `*.jks` 的例外）：
  - `fpa_app.jks` — alias `app` / 口令 `12345678`，证书 `CN=FPA, O=FunProject, C=GL`，SHA-256 `cbb0937ec5aea626ece338e40ea14c0c64e3cda3fab97cf9fc5d9e7376ec5ebd`
  - `lspatch_app.jks` — alias `key0` / 口令 `123456`，LSPatch 默认签名
- `SignatureProvider` 由单内置签名改为内置签名表 `BUILTIN_SIGNATURES`，首次启动逐个解包到 `files/custom_jks/` 并登记；旧的 `builtin_fpa` 条目会被清理
- 两个接口都按 BKS keystore 读取（`AppPatchHandler` 原本就有 JKS→PKCS12→BKS 的降级链），无需转换格式
- 签名列表排序改为按内置表顺序，FPA 官方签名固定第一位，自定义签名排后面

### APK 签名

- 构建密钥换成官方 FPA 私钥（BKS→PKCS12 转换，alias 仍为 `fpa`，口令 `12345678`），产出的 APK 证书回到官方 `cbb0937e…`，可覆盖安装官方版本
- 注意：`gradle/fpa_default.p12` 不入库，CI 仍然现场 `keytool` 生成，所以 **CI 产物与本地签名不同**；需要 CI 也一致时得把该 keystore 放进仓库 Secret

## [4.3] - 2026-12-06

修复「Patch 配置已失效，请重新选择应用」导致打补丁页直接退出、无法执行 Patch 的问题。

### 根因

`SignatureProvider.ensureBuiltinSignature()` 依赖 APK 里的 `assets/fpa_default.p12`，但仓库从未提交这个文件，构建脚本也没有把它塞进 assets。全新安装后签名列表为空，`AppPatchConfigActivity` 在拿到空列表时复用了「配置已失效」的文案并直接 `finish()`——用户既看不到真实原因，也没有任何补救入口。

### 修复

- `AppManager/build.gradle` 新增 `syncBuiltinSignatureAsset` 任务：构建时把 `gradle/fpa_default.p12` 复制到 `build/generated/builtinSignatureAssets/fpa_default.p12`，并通过 `sourceSets.main.assets.srcDirs` 并入 assets；文件不存在时清掉旧产物并给出告警，避免误打包
- `AppPatchConfigActivity` 遇到空签名列表时改为弹出说明对话框，提供「去添加签名」（打开签名管理，补完自动重建页面）与「重试」两个出口，不再静默退出
- 新增 `patch_signature_missing_title` / `patch_signature_missing_message` / `patch_signature_missing_action` / `patch_signature_missing_retry` 文案，与「配置已失效」区分开

### 注意

- 本版 APK 的签名证书为 `SHA-256 0774e218d1d6a95242dfccaa001b7739a7c915835bf27841c631a2444594db9c`，与 4.2 不同，升级前需先卸载旧版
- CI 每次运行都用 `keytool` 现场生成 keystore，因此每个 CI 产物的签名都不一样；若要长期可升级，应改为固定 keystore（仓库 Secret 注入）

## [4.2] - 2026-12-06

Android 17（API 37）适配修复版，对应 tag [`v4.2-android17`](https://github.com/crushAV/FPA-Android17/releases/tag/v4.2-android17)。

### 修复

- `AppHelper.checkApkIsPatched` / `checkIsXposedModule` 改为 try-with-resources，异常路径不再泄漏 `ZipFile` 句柄（此前每次刷新应用列表都会漏一个 fd）
- `InstallProvider.onStartCommand` 按 API 33+ 类型化读取 `Intent.EXTRA_INTENT`，并对 null 做保护，避免 `startActivity(null)` 崩溃；补上 `FLAG_ACTIVITY_NEW_TASK`
- `MainActivity.reloadPatchedAppList` 增加单次执行保护（`reloadingApps`），刷新回调前判断 `isFinishing()` / `isDestroyed()`
- `onDestroy` 中置空静态的 `onAppListChanged` 回调，避免静态字段长期持有 Activity
- 选 APK 复制的分支在 `openInputStream` 返回 null 时提示并直接返回，不再留下 0 字节的 cache 文件

### Android 17 适配

- 移除 targetSdk 35+ 下已失效的 `setStatusBarColor` / `setNavigationBarColor` / `setSystemUiVisibility`
- 主界面改用 `ViewCompat.setOnApplyWindowInsetsListener` 监听 `systemBars | displayCutout`，给根布局统一补 padding；同时移除该页重复的 `fitsSystemWindows`，避免两套逻辑叠加
- `AndroidManifest.xml` 开启 `android:enableOnBackInvokedCallback="true"`，跟随系统返回手势
- 16KB 页对齐核验：`lib/arm64-v8a/libfpa.so` 四个 PT_LOAD 段 Align 均为 `0x4000`，`zipalign -P 16` 校验通过

### 性能

- `PMAppProvider.getAppIconByPackageName` 增加 `LruCache<String, Drawable>(64)`，二次刷新不再逐个 `getPackageInfo` + `loadIcon`
- `PatchedAppAdapter` 开启稳定 ID，点击/长按监听器下沉到 ViewHolder 构造函数，`onBindViewHolder` 不再新建 lambda
- 应用列表启用 `setHasFixedSize(true)`

### 构建

- CI `Build APK` 修复：移除在 Node24 运行时崩溃的 `android-actions/setup-android`，改用 runner 自带 `sdkmanager`；`setup-java` 升到 v5
- `hook/lsplant`、`hook/lsplantnoline` 的 `CMakeLists.txt` 把 `DEBUG_SYMBOLS_PATH` 默认值移到首次使用之前，修复 `make_directory /arm64-v8a` 权限失败
- 签名改为 CI 里用 `keytool` 现场生成（alias `fpa`），仓库不再需要提交 `gradle/fpa_default.p12`
- 删除用不上的 Docker workflow

### 已知限制

- 仅编译 `arm64-v8a`
- 签名证书 `CN=FPA, OU=debug, O=FunProject`，SHA-256 `faaa520ea4e9d4f941838b825efbf48a04d21259e5feea72c562857b9316ea81`，与官方旧版证书不同，覆盖安装需先卸载旧版

## [4.1] 及更早

上游 `fun.fpa` 分支的变更，见 [上游仓库](https://github.com/fun-fpa/FPAPublic)。