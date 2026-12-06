# Changelog

本分支的变更记录，版本号沿用 `AppManager/build.gradle` 中的 `versionName`。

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