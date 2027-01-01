# FPA-Android17 v5.0 代码审查与缺陷修复报告（5.1）

- 审查基线：`crushAV/FPA-Android17` 标签 `v5.0-android17`（`versionCode 51`，`versionName "5.0"`）
- 修复版本：`5.1`（`versionCode 52`）
- 范围：`core/core`（Java 运行时 + native cpp）、`core/loader`、`hook/lsplant*`、`AppManager`（打包器 / 配置页 / 安装流程 / UI）
- 验证方式：本轮环境没有 Android SDK / NDK，未在本地编译；所有改动为静态审查后提交，交由 `.github/workflows/build.yml` 在 GitHub Actions 上构建验证（push / PR / workflow_dispatch），并在真机上做回归。

---

## 一、缺陷分级说明

- **P0**：必然触发或高概率触发，直接导致功能失效、进程崩溃、数据被破坏。
- **P1**：特定条件下触发（多进程、Android 14+、异常路径、并发等），导致偶发失败、泄漏或状态错误。
- **P2**：健壮性 / 资源管理 / 可维护性问题，长期运行或异常场景下暴露。

---

## 二、核心运行时（core/core）

### 1. [P0] NpSignBypass 的 Java IO 重定向从未生效
- 位置：`core/core/src/main/java/fpa/core/signbypass/NpSignBypass.java` `hookJavaIo`
- 问题：原代码先执行 `param.proceed()`，之后才调用 `redirectArg(param, target)` 修改构造参数。参数在原始构造调用执行时已被读取，事后修改既不会影响本次调用，也不会回报给调用方，等于 ZipFile / FileInputStream 的路径替换逻辑完全空转。
- 修复：把参数改写移到 `proceed()` 之前；同时补齐 `selfApk`、`source_apk_path` 为空时的保护，避免空指针。

### 2. [P0] 多进程并发解包互相截断
- 位置：`FPAInit.performFPAConfig`、`FPAHelper.extractSo`、`EmbeddedModuleProvider.extractModule`
- 问题：多进程应用（如使用 `android:process` 的 App、或系统重新拉起子进程）每个进程都会执行初始化，且都直接写到同一个目标文件（如 `<crc>.apk`、`<so>.so`、内置模块 apk）。两个进程同时 `FileOutputStream` 会互相覆盖/截断，最终文件长度可能不完整但已存在，后续校验或加载 dlopen/类加载直接失败或崩溃。
- 修复：
  - `FPAInit.extractEmbeddedApk`：先写 `<hash>-<pid>.tmp`，校验长度后再原子 `renameTo`；目标已存在且长度一致则直接复用；失败删除临时文件。
  - `FPAHelper.extractSo`：`<libName>-<pid>.so` 独立临时文件 + try-with-resources + 解包后大小校验。
  - `EmbeddedModuleProvider.extractModule`：临时文件带 pid、校验长度、失败清理。
- 影响：多进程 App 冷启动偶发"补丁失效""模块加载失败""dlopen 失败"一类难复现问题应消失。

### 3. [P1] 拷贝/解包异常被静默吞掉
- 位置：`core/core/src/main/java/fpa/utils/DataUtils.java`、`AppManager/.../utils/DataUtils.java`
- 问题：`copyStream` 内部 `catch (IOException)` 后仅打日志，不抛出。上层以为拷贝成功，继续使用被截断的文件（尤其是解包 APK/SO 场景）。
- 修复：捕获后包装为 `RuntimeException` 抛出，由上层决定清理与报错；所有调用点均已核对具备 try/catch 或 try-with-resources 清理逻辑。

### 4. [P1] getResourceAsStream 泄漏 ZipFile / JarFile 文件描述符
- 位置：`ModuleClassLoader.getResourceAsStream`、`FPAClassLoader.getResourceAsStream`
- 问题：为了在 APK 内查资源而新建 `ZipFile`/`JarFile`，但只返回 entry 的输入流，未在流读完后关闭底层 zip 句柄；资源访问频繁时 fd 持续增长，最终触发 `Too many open files` 或 GC 时 `StrictMode`/`FileCleaningTracker` 报错。
- 修复：把资源内容读入内存 `ByteArrayInputStream` 返回，同时用 try-with-resources 关闭 zip。资源均为 dex/配置等中小文件，内存开销可接受。

### 5. [P1] EmbeddedModuleProvider 并发与 CRC 缓存问题
- 位置：`EmbeddedModuleProvider.java`
- 问题：`preload` 无同步、无异常兜底；`CRC_CACHE` 使用普通 `HashMap` 多线程读写；`cachedCrc` 循环条件写成读到的字节判断，遇到 0 会提前结束（应为 `read != -1`）。
- 修复：`preload` 加 `synchronized` 并兜底 `Throwable`；缓存改 `ConcurrentHashMap`；CRC 循环修正为 `read != -1`。

### 6. [P1] FPAInit 配置解析与资源管理
- 位置：`FPAInit.performFPAConfig`、`initHookCore`、`injectFileProviderDexFile`、`loadFPALib`
- 问题：
  - 使用 `getString` 读取 `app_component_name`、`sign` 等字段，任一可选字段缺失即抛 `JSONException`，被外层 catch 后导致后续所有配置不再读取（例如 `standalone`、`ver` 等维持默认值）。
  - 多处 `ZipFile`/流在异常路径不关闭。
  - `initHookCore` 未判断 hook core 条目是否存在；`loadFPALib` 未判断 `extractSo` 返回空串。
  - `doLoop` 每 1 秒 sleep 一次的死循环线程没有任何作用，只是白耗资源。
- 修复：改用 `optString` + 默认值；全量 try-with-resources；补空条目/空路径检查；删除 `doLoop`。

### 7. [P1] AppEnv.isInMainProc NPE
- 位置：`core/core/src/main/java/fpa/hook/AppEnv.java`
- 问题：`processName.equals(packageName)` 在进程名尚未获取到（null）时抛 NPE。
- 修复：改为 `packageName != null && packageName.equals(processName)`。

### 8. [P2] AppEntry 委托解析重复尝试
- 位置：`core/loader/src/main/java/fpa/AppEntry.java`
- 问题：目标 App 没有自定义 `appComponentFactory` 时 `sDelegateResolved` 未置位，每次创建组件实例都会重新加锁尝试解析。
- 修复：无原始工厂时也标记已解析。

### 9. [P2] HookBridge 并发初始化
- 位置：`hook/lsplant/.../HookBridge.java`、`hook/lsplantnoline/.../HookBridge.java`
- 问题：`hookMap` 为普通 `HashMap`，首次 hook 若多线程并发调用可能丢条目。
- 修复：改为 `ConcurrentHashMap`。

---

## 三、签名绕过层

### 10. [P0] PMSignBypass 多处空指针与重复安装
- 位置：`core/core/src/main/java/fpa/core/signbypass/PMSignBypass.java`
- 问题：
  - `getPackageInfo` 返回 null 或 `packageInfo.packageName` 为 null 时，`AppEnv.packageName.equals(packageInfo.packageName)` 抛 NPE。
  - `hooksInstalled` 为普通 boolean，多线程同时进入会重复 hook 同一方法。
  - `hookHasSigningCertificate` 只覆盖了 `(String, byte[], int)` 签名，Android 上还存在 `(int uid, byte[], int)` 重载（以 uid 为目标包），部分系统版本走的是后者，导致部分签名校验未被拦截。
  - 摘要 hook 中算法名校验没有归一化，`SHA256` 与 `SHA-256` 两种写法会导致绕过漏判。
  - `checkAndFillTargetAppSign` 的 ZipFile / 流没有 try-with-resources，`applicationInfo.sourceDir` 或 `sign` 字段为空时 NPE。
  - `replaceSignature` 未判空。
- 修复：上述逐项补齐：null 安全比较、`AtomicBoolean.compareAndSet`、遍历两个重载（uid 与 `Process.myUid()` 比对）、算法名去 `-` 后大写归一化、try-with-resources + 判空 + `optString`。

### 11. [P1] Native 层 seccomp 通知线程内存泄漏
- 位置：`core/core/src/main/cpp/sign_bypass.cpp`、`sign_bypass_mix.cpp`
- 问题：`NOTIF_RECV` 失败分支直接 `continue`，未 `free(req)`/`free(resp)`；`malloc` 返回空也没有检查。被拦截的 IO 次数多时泄漏累积。
- 修复：补 malloc 判空与失败分支释放。

### 12. [P1] np_io_redirect 状态竞争与误报安装成功
- 位置：`core/core/src/main/cpp/np_io_redirect.cpp`
- 问题：`g_stat_hit` 多线程非原子自增（数据竞争）；`g_installed = true` 在安装动作前就置位，安装失败时后续调用直接返回"已安装"，重定向完全失效。
- 修复：`g_stat_hit` 改 `std::atomic<int>` + `fetch_add`；新增 `g_install_ok` 记录实际结果，重复调用返回上次结果，不再假装成功。

### 13. [P1] xp_plt_redirect 轮询线程数据竞争
- 位置：`core/core/src/main/cpp/xp_plt_redirect.cpp`
- 问题：后台轮询线程与刷新逻辑无锁读取 `g_patched.size()`，与主线程写入并发属于未定义行为；`g_slots` 只写不读，每轮都在膨胀。
- 修复：新增加锁的 `patched_count()` 统一读取；删除 `g_slots`。

---

## 四、打包器（AppManager / patcher）

### 14. [P0] writeTargetApkNoNested 在开启文件提供器时产出损坏/不完整的 dex 布局
- 位置：`AppManager/src/main/java/fun/fpa/patcher/AppPatchHandler.java`
- 问题：`inject_file_provider` 为真时往 `classesN.dex` 槽位写 `fpa/fp` dex，但原逻辑取的是 `i + 1` 槽位，且没有补写 `fpa/fp` 条目引用；同时 `classesN` 槽位若本身被占用或中间有空缺，会出现 dex 命名不连续，Android 只按连续序号加载 `classes*.dex`，导致注入的 fp dex 不被加载，文件提供器初始化失败。
- 修复：抽出 `addDexAtFirstFreeSlot` 统一寻找第一个空闲 `classesN.dex` 槽位顺序追加；抽出 `addHookCorePayloads`，与 `fpa/fp` 成对写入；重写 `writeTargetApkNoNested` / `writeTargetApk` 的流关闭逻辑。

### 15. [P0] get_signature 在 Android 14+ 取不到签名直接 NPE
- 位置：`AppPatchHandler.get_signature`
- 问题：Android 14（API 34）起 `PackageInfo.signatures` 在部分场景返回 null，需改用 `signingInfo.getApkContentsSigners()`；原代码直接遍历 `signatures` 或者在取签名失败时返回空，导致后续 NPE 或错误判断。
- 修复：`GET_SIGNATURES | GET_SIGNING_CERTIFICATES`，优先读取 `signingInfo`，为空再回退 `signatures`，都失败抛 `IOException`（由上层提示）。

### 16. [P1] .apks 解包路径与条目处理不正确
- 位置：`AppManager/src/main/java/fun/fpa/patcher/Patcher_PrePatch.java`
- 问题：遍历 zip 所有条目（包括 `toc.pb`、`META-INF` 等非 APK 文件）全部写出；未跳过目录；未防 `../` 路径穿越；父目录不存在时 `FileOutputStream` 抛 `FileNotFoundException`；异常路径 zip 与流不关闭；`base.apk` 缺失没有明确报错。
- 修复：ZipFile try-with-resources、跳过目录、仅解压 `.apk`、拒绝 `../` 路径、`mkdirs` 父目录、base.apk 缺失抛错、流全部关闭。

### 17. [P1] reloadSourceApk / extractSourceApk 资源泄漏
- 位置：`AppPatchHandler.reloadSourceApk` 等
- 问题：ZipFile 与流在异常时不关闭，解包失败会留下临时文件。
- 修复：重写为 try-with-resources，失败删除临时文件。

### 18. [P1] writeTargetApk 多处遗漏流关闭
- 位置：`AppPatchHandler.writeTargetApk`、`startPatch`、`addEmbeddedModules` 调用链
- 问题：`zf`、`insDex`、`fp` 输入流未关闭；`startPatch` 的 `zf` 未在 finally 中关闭。
- 修复：全部改为 try-with-resources / finally 关闭。

### 19. [P2] 独立模式状态在重新 Patch 时丢失
- 位置：`AppPatchConfigActivity`
- 问题：配置页可勾选独立模式，但未通过 Intent 传递 `standalone`，重新打开配置页或转交打包时状态丢失，生成非预期的补丁形态。
- 修复：新增 `EXTRA_STANDALONE`，创建 Intent 与回读配置时保留该字段。

### 20. [P2] 版本号输入未校验范围
- 位置：`AppPatchConfigActivity.startPatch`
- 问题：允许填入任意整数，写入 manifest 后可能为负数或超过 Android 允许的版本号上限，安装时包管理器直接拒绝。
- 修复：校验 `1..2100000000`。

### 21. [P2] 预置 APK 清理逻辑
- 位置：`AppPatchConfigActivity.showPrebuiltApkActions`
- 问题：`files` 为 null 时崩溃；打包失败后临时文件残留，且 `extra_app_apk_path` 仍指向残留文件，下次操作可能继续用坏文件。
- 修复：null 保护、失败删除临时文件并重置路径。

### 22. [P2] 主界面后台扫描未兜底导致崩溃与卡死加载框
- 位置：`AppManager/src/main/java/fun/fpa/MainActivity.java` `syncPatchedAppScopes`、`reloadPatchedAppList`
- 问题：后台线程未捕获异常会直接崩溃进程；`reloadPatchedAppList` 中异常会导致 loading 弹窗不消失、列表清空逻辑不再执行。
- 修复：加 `try/catch (Throwable)` + 日志；UI 清理统一放 `finally` 中 `runOnUiThread`。

### 23. [P2] AppPatchDialog 签名比较与导出文件处理
- 位置：`AppManager/src/main/java/fun/fpa/patcher/AppPatchDialog.java`
- 问题：`getApkSign(...).equals(getInstallSign(...))` 两侧都可能返回空串或重复调用；导出 APK/APKS 时流未用 try-with-resources，失败时 `copyStream` 现在会抛异常，可能留下半截文件且 Toast 报错与实际不一致。
- 修复：改用 `TextUtils.equals` 并只取一次局部变量；导出改用 try-with-resources，失败删除目标文件后抛出。

### 24. [P2] PMUtils.isapks 资源泄漏
- 位置：`PMUtils.java`
- 问题：ZipFile 未在异常路径关闭。
- 修复：try-with-resources。

---

## 五、已确认但本轮不修改的事项

- `resolveApiLevel` 对 `apiLevel > 102` 的现代模块返回的 wrapper 计划仅包含 `xp102`，没有像 100/101 那样带 `xp89` 兜底。现有模块均未声明高于 102 的 API，暂不改动，避免破坏现有加载顺序。
- `CHANGELOG.md` 原有 `[5.0]` 段落中关于 `ModuleClassLoader` 继承 `InMemoryDexClassLoader` 的描述与实际实现（`PathClassLoader` + 只读权限）不一致，属于历史文档过期，保留原文并在 5.1 中按实际实现重新描述，未改写历史条目。
- 上述修复未在本地编译或真机验证，以 GitHub Actions 构建与真机安装、多进程应用冷启动、Android 14+ 设备过签为准。
