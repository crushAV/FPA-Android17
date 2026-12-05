# FPA Android 17 适配与二次开发 — 交接文档

> **⚠️ 先读这段，不要重复已做的工作**
>
> **代码已经是改动完成的最终状态，直接在当前工作副本上继续即可，不需要重做任何修改。**
>
> - 工作副本：`/root/workspace/fpa-work/FPAPublic`（**未纳入 git**，改动只存在于文件系统）
> - 三个模块均已编译通过：`:core:core` / `:core:loader` / `:AppManager`
> - 产物：`release/~FPAApp.Apk`，签名 SHA-256 `cbb0937e...6ec5ebd`
> - 备份：`/root/workspace/fpa-work/FPAPublic.bak-1524`（改动前的原始状态）
>
> **抖音登录提示问题已经排查了 8 个方向，全部无效，不要再从签名校验入手。**
> 详见「三、已知问题 → 问题 1」里的尝试对照表。核心结论：
>
> - 文件重定向、模块枚举过滤、maps 净化、PackageManager 签名替换**已全部实现并验证生效**，但都没解决问题
> - 检测来自 native 安全 SDK `libmetasec_ml.so` 生成的 `ts_sign`，由服务端判定
> - `/root/uploads/官网版本.apk` 是**官方签名**（`CN=Aweme Douyin, O=ByteDance`），可直接用于容器方案；`抖音_41.3.0.apk` 是 FPA 补丁产物（`CN=FPA`），仅用于对照
>
> 如果要做虚拟化/多开容器方案，本文档之外基本可以另起炉灶——那条路不依赖与安全 SDK 对抗。

> 本文档面向接手开发的新会话。阅读顺序建议：先看「当前状态」，再看「已知问题」，最后看「改动清单」。

## 一、工程位置与环境

| 项 | 值 |
| --- | --- |
| 工程根目录 | `/root/workspace/fpa-work/FPAPublic` |
| 产物输出 | `release/~FPAApp.Apk`（签名版）、`release/~FPAApp-unsigned.Apk`；v3.9 最终签名版 md5 `edbf1d7800844ffe09a925064702227f`（8296028 字节，versionCode 39，minSdk 32） |
| 已交付副本 | `/root/workspace/fpa-work/FPA-Android17.apk` |
| Android SDK | `/root/Android/Sdk`（`local.properties` 已配置） |
| NDK | `28.2.13676358` |
| CMake | `4.1.2`（`3.22.1` 也在，但 lsplant 需要 3.28+） |
| JDK | `/usr/lib/jvm/java-21-openjdk-amd64` |
| Gradle | 9.9.1（wrapper 已固定） |
| AGP | 9.5.2 |
| compileSdk / minSdk / targetSdk | 全部 37 |

### 构建命令

```bash
cd /root/workspace/fpa-work/FPAPublic

# 只编译某个模块（快，用于验证代码）
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew --no-daemon --offline :core:core:assembleRelease
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew --no-daemon --offline :AppManager:compileReleaseJavaWithJavac

# 完整打包（约 2.5 分钟，含 d8/zipalign/apksigner）
nohup env JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew --no-daemon packageFpaRelease \
  -PfpaD8=/root/Android/Sdk/build-tools/36.0.0/lib/d8.jar \
  -PfpaAndroidJar=/root/Android/Sdk/platforms/android-37.0/android.jar \
  -PfpaZipalign=/root/Android/Sdk/build-tools/36.0.0/zipalign \
  -PfpaApksigner=/root/Android/Sdk/build-tools/36.0.0/lib/apksigner.jar \
  > /tmp/pack.log 2>&1 &
```

**注意**：完整打包耗时超过单次 `Bash` 工具 120s 上限，必须用 `nohup ... &` 后台跑，然后分次 `tail /tmp/pack.log` 查看。

### 环境坑（已踩过）

1. `android-37.0` 平台目录是手动从 `android-37.1` 复制并改 `package.xml`/`source.properties` 的，**不要删**
2. NDK 只有 28.2 和 30.0，各模块已统一指向 28.2，**不要再改回 26.x/27.x**（会触发 2GB 下载）
3. `gradlew` 原本是 CRLF 换行，已改为 LF，否则报 `sh\r: No such file`
4. 磁盘剩余约 9-10G，下载大 APK 后注意清理

## 二、当前状态

### 已完成（全部编译通过、打包验证）

1. **Android 17 适配**：native 层跳过 ART 内部 hook + 符号缺失降级；Java 层替换被移除的 `BaseDexClassLoader`/`DexFile` 内存构造器
2. **工具链升级**：AGP 8.5.2→9.5.2，Gradle 8.7→9.9.1，compileSdk/minSdk/targetSdk 全 37
3. **内置 FPA 默认签名**：`CN=FPA, O=FunProject`，SHA-256 `cbb0937ec5aea626ece338e40ea14c0c64e3cda3fab97cf9fc5d9e7376ec5ebd`，来自 xpatch-manager 的 `assets/xp/sign/fpa`
4. **三套过签引擎**：FPA（0-3 档）/ NPatch（0-4 档）/ XPatch（1-4 档）
5. **实验过签引擎**（engine=3）：保留已有过签(1) / 联合(2) / 抖音(3)
6. **AppEntry 工厂委派**：把实例化钩子转交回目标应用原工厂
7. **签名替换链路修复**：`SigningInfo` 不可变对象误用、空签名补齐、历史签名补齐
8. **渠道块保留**：重签时把 `0x71777777` / `0x71777775` 原样带到产物
9. **native 自检**：`FPAInit.verifySelfApkRedirect()` 验证重定向是否生效
10. **UI 重排**：主界面 RecyclerView 化、FAB 精简、设计 token 化；配置页结构重排
11. **过签增强已移除**：`SignEnhance` 类及其 UI 全部删除，能力并入 `PMSignBypass`

> 第 4-5 项的改动详见「六、本次会话改动清单」。

### 版本信息

- `versionCode 39` / `versionName "3.9"`（3.9 起递增，38 对应原 `3.8`）
- 签名证书 SHA-256 必须与 `libfpacore.so` 内嵌的 `FPA_EXPECTED_SIGN_CERT_SHA256` 一致，**换签名必须重新打包，否则目标应用启动直接 abort**

## 三、已知问题（新会话优先看这里）

### 问题 1：抖音 41.3.0 登录时提示「版本过低或经非官方渠道下载」【未解决，已排除大量方向】

**现象**：抖音打补丁后能正常启动、能刷视频，**只有走到登录时才弹这个提示**。官方原版无提示。

**关键时间线**（每一轮都是真机测试后的结论，不要重复这些方向）：

| 尝试 | 改动 | 结果 |
| --- | --- | --- |
| 1 | 保留 APK Signing Block 的渠道块 `0x71777777` | 已生效，**仍提示** |
| 2 | 去掉 `<queries><package name="fun.fpa"/>` | **仍提示** |
| 3 | `SigningInfo` 重建（修正不可变对象误用） | 已生效，**仍提示** |
| 4 | 空签名补齐 + 历史签名补齐 | 已生效，**仍提示** |
| 5 | 安装来源伪造 `getInstallerPackageName` | **已撤销**，见下方说明 |
| 6 | `/proc/self/maps` 过滤 FPA 自身 so | **仍提示** |
| 7 | `dl_iterate_phdr` 过滤注入模块 | **仍提示** |
| 8 | 原生 / 联合 / 抖音 / NPatch 四套档位 | **全部仍提示** |

**已确认的事实**：

1. **文件重定向生效**。自检日志证明：
   ```
   redirect check patchSize=357605173 readViaPatchPath=357605173 originSize=357605173
   ```
   补丁包实际 366,129,491 字节，但用补丁包路径读出来是 357,605,173（原包大小）。说明 `open`/`stat` 都被替换成原包，安全 SDK 打开 `base.apk` 拿到的是官方内容。

2. **NPatch 也失败**。用户实测 NPatch 打的抖音同样提示，说明这不是 FPA 特有缺陷。

3. **抖音没有硬编码 FPA 特征**。`fpa/`、`libfpacore`、`FpaApplication` 等字符串只出现在 FPA 自己注入的 `classes55.dex` 里，抖音代码中不存在。

**已定位的检测链路**：

```
MSManager.frameSign(String path, int scene)        ← classes20/22/52
    ↓
ms.bd.c.w3.a(0x200000a, scene, handle, path, null) ← classes52，public static native
    ↓
libmetasec_ml.so（字节跳动安全 SDK）
    ↓
返回 String[] → 组装成 ts_sign / ts_sign_ree 等字段
    ↓
随登录请求上报 → 服务端判定 → 下发提示
```

相关字段：`ts_sign`、`ts_sign_ree`、`ts_sign_verify_result`、`ts_sign_tlb_verify_result`、`sec_ts`、`attestSign`。另有 AB 开关 `enable_apk_contents_signers` 控制是否携带 APK 签名。

**为什么 Java 层和常规 native hook 都无效**：

- `ms.bd.c.w3.a(...)` 是 `public static native`，Java 侧到此为止
- `libmetasec_ml.so` 字符串全加密（静态提取只能得到极少量明文），`JNI_OnLoad` 通过 `TPIDR_EL0` 动态解析，属于反调试设计
- 该 so 导入了 `dl_iterate_phdr`、`fork`、`system`、`access`、`fstatfs`、`dlopen`、`dlsym`、`__system_property_get`、`sysinfo` 等，具备完整的自检能力
- 已覆盖的 hook 面（`open`/`openat`/`fopen`/`stat`/`statx`/`faccessat`/`readlinkat`/`dl_iterate_phdr`/maps 净化/PackageManager 各入口）中没有一条能阻断检测

**关于安装来源方案（已撤销）**：

曾尝试 hook `getInstallerPackageName` 返回官方商店包名。**该方案无效**，因为：

- FPA 免 root 打补丁改签名后，包名相同签名不同，系统不允许与原版共存，**装补丁包前必须先卸载原版**
- 卸载后 `getInstallerPackageName()` 只能返回 `null`，打包时取不到任何有效值
- 复查抖音 dex 后发现 `getInstallerPackageName` 只出现在反射缓存表 `LX/0C19;-><clinit>`，无业务调用

**结论与建议**：

客户端侧已覆盖的路径均无效，判断为抖音采用了**服务端 + native 自检**的组合判定，且自检数据源不在常规 hook 面内。

新会话若继续，建议按以下顺序：

1. **抓包对比 `ts_sign`**：官方包与补丁包各抓一次登录请求，看该字段的实际差异。需要真机装 CA 证书并处理证书固定，工作量较大但信息量最高。
2. **评估虚拟化/多开方案**：VirtualApp 类框架下抖音读取的是未修改的原始 APK，签名、包内容、模块列表全部真实，不需要与安全 SDK 对抗。这是当前更现实的路径。

**素材位置**：
- 官方包（vivo 商店）：`/root/uploads/官网版本.apk`（357 MB）
- 官方包（独立渠道）：`/root/uploads/抖音_41.3.0.apk`（366 MB）
- 网盘原始压缩包：`/root/uploads/apks.zip`（723 MB，md5 `97816894713d16ed36df52de88250578`）

---

### 问题 2：真机验证依赖用户手动操作

**根因**：本机无 KVM、无 aarch64 运行环境，模拟器起不来（缺 `libpulse.so.0`），也没有连接 adb 设备。

所有 native 行为的验证都依赖：用户在真机上装包 → 打补丁 → 启动 → 回传日志。日志路径：

```
/sdcard/Android/media/com.ss.android.ugc.aweme/.logs/_framework/logs.log
```

**注意**：native 层的 `__android_log_print` 输出到 **logcat**，不会进上面这个文件。需要观测 native 行为时，必须通过 JNI 回调或 Java 侧自检间接暴露（可参考 `FPAInit.verifySelfApkRedirect()` 的写法）。

---

### 问题 3：seccomp BPF 跳转偏移（已重构，v3.9）

`sign_bypass_mix.cpp` 的 `mix_io_redirect_register()` 原来是 40 条手写 `BPF_JUMP(..., 30, 0)` 魔数，新增 syscall 要重算后面全部偏移。

**已在 3.9 改为表驱动**：`MIX_GUARDED_SYSCALLS[]` 声明每个 syscall 的 `nr` 与 magic 参数位，偏移在编译期算出。参数位相同的 syscall 共用一个 magic 块，最终生成 39 条指令（移掉 openat2 后）。

改动时注意：

- **参数位写错不会编译报错，会自锁**。FPA 自身的 `syscall(..., SECMAGIC)` 若 magic 不在表里声明的参数位，就会被自己的过滤器拦回 notify 线程，而 notify 线程此时正阻塞在该 syscall 上。已在源码里用 `static_assert` 钉住路径类 syscall 的参数位（`mix_read_remote_path` 固定读 `args[1]`）。
- **`BPF_JUMP(code, k, jt, jf)` 的 jt 是「条件成立时跳过的指令数」**，目标下标 = 当前下标 + jt + 1。手改这个文件时最好用用户态解释器跑一遍，不要手算。
- **`openat2` 已清理**（v3.9）。原实现把它拦进 handler 后只打一行 `openat2 not support` 就 CONTINUE，既不重定向也不报错。它的参数布局与 openat 不同（`how` 结构体在 `args[2]`），无法复用现有重定向逻辑，因此改为直接放行、不再拦截。若以后要真正支持 openat2，需要单独解析 `struct open_how`。
- 离线验证方法：从源码抽出过滤器构造段，用用户态 BPF 解释器对新旧版本跑同一批 `(nr, magic 参数位)` 组合。

## 四、核心架构速查

### 过签档位全景（`core/core/src/main/java/fpa/hook/AppEnv.java`）

```
引擎：FPA=0 / NPATCH=1 / XPATCH=2 / EXPERIMENTAL=3
FPA 档：DISABLE=0 / SECCOMP=1 / HOOK=2 / MIX=3
实验引擎档：KEEP_EXISTING=1 / COMBINED=2 / DOUYIN=3
```

**档位编号在不同引擎下含义不同**，由 `SignBypass` 按 engine 分派：
- FPA 引擎：0 none / 1 seccomp / 2 hook(Dobby) / 3 mix
- NPatch 引擎：0 关闭 / 1 basic / 2 high / 3 extreme / 4 seccomp
- XPatch 引擎：1 seccomp / 2 dobby / 3 mix / 4 plt
- 实验引擎：1 保留已有过签 / 2 联合 / 3 抖音

> 过签增强（`SignEnhance`）已整体移除，不再有 `bypass_sign_enhance` 配置项。

### 产物 config.json 字段（`fpa/config.json`）

```json
{
  "hook_core": 0,                    // 0 LSPlant / 1 Pine / 2 LSPlantNoInline
  "app_component_name": "...",       // 目标应用原 appComponentFactory
  "sign": "[hex...]",                // 官方签名（每项是证书 DER 的 hex）
  "ver": 38,
  "build_nonce": "...",
  "bypass_sign_engine": 0,           // 0 FPA / 1 NPatch / 2 XPatch / 3 实验
  "bypass_sign_type": 1,             // 见上方档位
  "app_application_name": "...",     // 目标应用原 Application（仅抖音档写入）
  "dynamic_mode": false,
  "fp": false,                       // 注入文件提供器
  "real_version_code": -1
}
```

### 关键文件地图

**注入链路（启动顺序）**
```
AppEntry (静态块) → AppStubLoader.load()
  → 读 config.json 的 app_component_name（缓存原工厂名）
  → 加载 fpa/core.dex → CoreEntry.loadAppInPack()
    → FPAInit.startInit()
      → performFPAConfig()      读 config.json
      → initHookCore()          加载 fpa/hook_core.dex（lsplant/pine）
      → SignBypass.enable()     ← 过签在这里启用（实验引擎走 enableExperimental）
      → verifySelfApkRedirect()  自检：确认 native 重定向生效
      → ModuleLoader.loadModule() 加载 Xposed 模块
  → restoreComponentFactory()   仅实验引擎的「保留已有过签」档会改回原工厂
```

**过签相关**
| 文件 | 职责 |
| --- | --- |
| `core/.../signbypass/SignBypass.java` | 引擎/档位分派，实验引擎单独走 `enableExperimental` |
| `core/.../signbypass/DouyinSignBypass.java` | 抖音档：联合档 + sourceDir 回落 |
| `core/.../signbypass/PMSignBypass.java` | PM 层签名替换（原有） |
| `core/.../signbypass/ComboSignBypass.java` | 联合档 |
| `core/.../signbypass/NpSignBypass.java` | NPatch 引擎（含可复用的 Java IO 层） |
| `core/.../signbypass/XpSignBypass.java` | XPatch 引擎 |
| `core/.../cpp/bypass_state.{h,cpp}` | **共享路径状态**（np/xp 共用，勿再各建一份） |
| `core/.../cpp/combined_bypass.cpp` | 联合档 native 入口 |
| `core/.../cpp/np_io_redirect.cpp` | open/stat 重定向 + 大小伪装 |
| `core/.../cpp/xp_plt_redirect.cpp` | GOT/PLT 槽改写（移植自 xpatch） |

**UI 相关**
| 文件 | 职责 |
| --- | --- |
| `AppManager/.../MainActivity.java` | 主界面；列表用 `PatchedAppAdapter` |
| `AppManager/.../PatchedAppAdapter.java` | **直接继承 RecyclerView.Adapter**，不要换回 ListAdapter（R8 会优化掉导致列表恒空） |
| `AppManager/.../patcher/AppPatchConfigActivity.java` | 配置页；引擎/档位联动 |
| `AppManager/res/values/dimens.xml` | 设计 token：6 档字号 / 3 档圆角 / 5 档间距 |
| `AppManager/.../repo/RepoCache.java` | 仓库列表冷启动预取 |

## 五、重要设计决策（避免回退）

1. **`PatchedAppAdapter` 不能用 `ListAdapter`**：release 构建开 R8 后，`ListAdapter`/`DiffUtil` 的提交通路会被整体优化掉，`submitList` 调用点消失导致列表恒空。已验证过。
2. **native 路径状态必须共用 `bypass_state`**：`np_io_redirect` 和 `xp_plt_redirect` 若各持一份 `g_self`/`g_source`，多机制同时启用时匹配会不一致。
3. **联合档刻意不叠 Dobby 的 openat inline hook**：与 seccomp 抢同一个 syscall，两套机制改写同一结果只会增加崩溃风险。
4. **`SignBypass.enable()` 不再有 `try/finally`**：过签增强已移除，不需要保证收尾逻辑。
5. **内置签名不可删**：`SignatureProvider.removeCustomSignature` 对 `builtin_fpa` 走复原而非删除；`getSignatures()` 每次读取前自检。
6. **打包必须 `zipalign -P 16`**：`extractNativeLibs=false` + 16KB 页设备要求。
7. **日志查看器路径**：`/sdcard/Android/media/<目标包>/.logs/_framework/logs.log`，引导阶段用 `AppStubLoader.bootstrapLog()` 写（不依赖 `AppEnv`）。

## 六、本次会话改动清单

### v3.9（seccomp 重构 + 健壮性 + UI 收敛）

- `core/core/src/main/cpp/sign_bypass_mix.cpp`
  - `mix_io_redirect_register()` 改为 `MIX_GUARDED_SYSCALLS[]` 表驱动，偏移编译期算出；新增 `static_assert` 钉住路径类 syscall 的 magic 参数位；`MIX_MAGIC_SLOT_ARGS` 上加了范围断言。指令数 40 → 39（移除 openat2）。
  - `mix_seccomp_notify_handler()`：补上 `malloc` 失败校验；`SECCOMP_IOCTL_NOTIF_RECV` 失败时释放 `req`/`resp`（原来直接 return，每次失败泄两块内存）；`EBADF`/`EINVAL`/`ENOSYS` 时 `pthread_exit`，避免 fd 失效后 `while(true)` 空转烧 CPU。
  - 移除 `openat2` 死分支（BPF 拦进来后 handler 只打日志、从不重定向）。
- `core/core/src/main/cpp/sign_bypass.cpp`：同步移除 `openat2` 分支，BPF 从 8 条减为 7 条（`openat` 的 jt 从 2 改为 1）。已用用户态 BPF 解释器验证：新旧差异只出现在 `openat2` 上。
- `AppManager/build.gradle`：`versionCode 39` / `versionName "3.9"`。
- 过签引擎改名：`FPA 原生` → `FPA`（中英文与 BUILD.md/HANDOVER.md 同步）。
- 实验过签引擎只保留「保留已有过签」：删除 `BYPASS_EXP_COMBINED`/`BYPASS_EXP_DOUYIN` 常量、档位项与摘要分支；`AppPatchHandler` 去掉抖音档的 queries 跳过逻辑；`ComboSignBypass`/`DouyinSignBypass` 类保留但已无调用入口。
- 日志查看：菜单新增「清空日志」，含全文件权限检查、确认弹框、后台删除后重新载入。
- 日志页顶部：原布局用 `FrameLayout` 叠放，toolbar 设了 `paddingEnd="168dp"` 给右侧来源标签让位。删掉该 padding 后，来源标签直接盖住了 toolbar 的溢出按钮，导致复制/导出/清空三项完全不可见。改为 `LinearLayout` 横排（toolbar + `Space(weight=1)` + 来源标签），从结构上避免重叠。
- minSdk：12 个模块统一 37 → **32（Android 12）**。
- 档位归一化修复：`PatchConfig.normalizeBypassSignType(int)` 原来签名里没有 engine，却用 FPA 引擎的档位范围去校验，导致 NPatch 的 2/3/4 档与 XPatch 的 2/3/4 档全部被误改成 seccomp。新增 `normalizeBypassSignType(int engine, int type)` 重载，两个调用方改为传入引擎；`Patcher_PrePatch` 同时补读 `bypass_sign_engine`（之前重打旧补丁包时引擎总是回到 FPA）。
- 配置页三组选择器（Hook 核心 / 过签引擎 / 档位）改单排：外层 `HorizontalScrollView` + `ChipGroup` 的 `singleLine="true"`，宽度改为 `wrap_content`。

### v3.8（首轮）

### 新增文件

**native（`core/core/src/main/cpp/`）**
- `bypass_state.h` / `bypass_state.cpp` — 共享重定向状态 + `note_probe()` 探测
- `combined_bypass.cpp` — 联合档 native 入口
- `np_io_redirect.cpp` — NPatch 引擎 native（含 `dl_iterate_phdr` 过滤）
- `xp_plt_redirect.cpp` — XPatch PLT 档（移植自 xpatch-manager）

**Java（`core/`）**
- `signbypass/ComboSignBypass.java` — 联合档
- `signbypass/DouyinSignBypass.java` — 抖音档（继承联合档，不写 queries 指纹）
- `signbypass/NpSignBypass.java`
- `signbypass/XpSignBypass.java`
- `core/module/ModuleClassLoader.java`

**管理器**
- `PatchedAppAdapter.java`（独立文件，勿改回 `ListAdapter`）
- `repo/RepoCache.java`
- `res/values/dimens.xml`
- `res/menu/log_viewer_menu.xml`
- 若干 drawable：`icon_more` / `icon_repo` / `icon_signature` / `icon_chevron_*` / `bg_app_icon`

### 已删除文件

- `signbypass/SignEnhance.java` — 过签增强整体移除，能力并入 `PMSignBypass`

### 主要修改

**构建**
- `gradle/libs.versions.toml` — AGP 9.5.2、AndroidX 升级
- `gradle/wrapper/gradle-wrapper.properties` — Gradle 9.9.1
- `gradle/fpa-packaging.gradle` — 默认签名换 `fpa_default.p12`、`zipalign -P 16`、`ExecOperations` 适配 Gradle 9
- 各模块 `build.gradle` — compileSdk/minSdk 37、NDK 28.2、CMake 4.1.2

**签名与过签**
- `patcher/PatchConfig.java` — 引擎常量新增 `BYPASS_ENGINE_EXPERIMENTAL=3`；档位收敛为 FPA 0-3、实验 1-3；移除 `ENHANCE_*` 与增强字段
- `patcher/AppPatchHandler.java` — 新增 `old_application_name` 字段；`generateConfigJson()` 去掉增强项
- `signbypass/SignBypass.java` — 实验引擎走独立 `enableExperimental()`；去掉 `SignEnhance` 调用
- `signbypass/PMSignBypass.java` — **`replaceSignature` 重写**：`SigningInfo` 用公开构造器重建（原代码改的数组是副本，无效）；空签名时用 `buildSigningInfo` 新建；历史签名与当前一致；新增 `hookPackageManagerGetPackageInfo()` 直接 hook PM 取包入口
- `hook/AppEnv.java` — 引擎/档位常量调整，移除增强常量与 `injectedApplicationName`
- `core/FPAInit.java` — 移除增强读取；新增 `verifySelfApkRedirect()` 自检
- `loader/AppStubLoader.java` — 移除 Application 类名改写逻辑；`restoreComponentFactory` 判定改为实验引擎 + 档位 1

**native 探测与净化**
- `cpp/np_io_redirect.cpp` — `open`/`openat`/`fopen` 接入 `note_probe()`；新增 `is_injected_module()` 与 `dl_iterate_phdr` 拦截
- `cpp/bypass_state.cpp` — 新增 `caller_module()`（`dladdr` 反查）与 `note_probe()`，最多记 24 条
- `cpp/sign_bypass_mix.cpp` — 新增 `mix_proc_map_is_injected_lib()`，maps 净化时移除 FPA 自身 so

**Android 17 适配**
- `hook/lsplant/src/main/cpp/{common,lsplant,art/**}.cxx` — SDK>=37 跳过 ART 内部 hook；符号缺失降级
- `hook/lsplantnoline/...` — 同上同步
- `core/core/src/main/java/fpa/core/FPAClassLoader.java` — 改组合 `InMemoryDexClassLoader`
- `core/core/src/main/java/fpa/core/module/ModuleLoader.java` — 三层加载器
- `core/core/src/main/java/fpa/core/FPAInit.java` — file provider 注入改公开 API；`createFakeInstrumentation` 修正字段查找（必须用 `Instrumentation.class`，子类 `getDeclaredFields` 拿不到 `mThread`/`mAppContext`）
- `core/core/src/main/cpp/sigkiller/xh_util.c` — 补 `PAGE_SIZE`/`PAGE_MASK`

**渠道块保留（apkzlib）**
- `apkzlib/utils/SigningBlockUtils.java` — 新增 `extractCustomBlocks(File)`，白名单只取 `0x71777777` 与 `0x71777775`
- `apkzlib/sign/SigningOptions.java` — 新增 `extraSigningBlocks`
- `apkzlib/sign/SigningExtension.java` — 签名块定稿后、`directWrite` 前注入

**UI**
- `res/layout/activity_main.xml` — RecyclerView + 主 FAB + 更多按钮
- `res/layout/app_patch_config_root.xml` — 四卡结构重排；新增实验引擎 chip；删除增强卡片
- `res/layout/activity_app_patch_config.xml` — 底部摘要
- `res/values{,-en}/strings.xml` — 新增 `patch_bypass_engine_experimental`、`patch_bypass_douyin`；删除 `patch_enhance_*`
- `res/values{,-night}/{colors,themes}.xml` — 补 surfaceContainer 色阶

### 调试期临时产物（新会话可清理）

- `FPAInit.verifySelfApkRedirect()` — 每次启动打一行 `redirect check`，确认重定向生效后可保留或删除
- `PMSignBypass.replaceSignature()` 的 `replaceSignature hadSig=... hadInfo=...` 日志，限 6 条
- `np_io_redirect.cpp` 的 `note_probe()` — 只写 logcat，不影响功能

## 七、待办与建议优先级

| 优先级 | 事项 | 说明 |
| --- | --- | --- |
| P0 | 抓包对比 `ts_sign` | 官方包与补丁包各抓一次登录请求，看该字段差异。需真机装 CA 证书并处理证书固定，工作量较大但信息量最高 |
| P0 | 评估虚拟化/多开方案 | VirtualApp 类框架让抖音读取未修改的原始 APK，绕开与安全 SDK 对抗。当前更现实的路径 |
| P1 | 真机验证三套引擎 | NPatch、XPatch 尚无系统性真机记录（NPatch 已知对抖音无效） |
| P2 | 重构 seccomp BPF 偏移 | 手写跳转偏移过于脆弱，建议改为数组 + 自动计算 |
| P3 | ~~版本号同步~~ | 已完成：3.9 / versionCode 39 |

### 新会话建议阅读顺序

1. **本文档「问题 1」** — 有完整的尝试记录和排除清单，**不要再重复那些方向**
2. `PMSignBypass.java` — 签名替换的实际实现，注意 `SigningInfo` 是不可变对象
3. `sign_bypass_mix.cpp` — `/proc` 净化与 seccomp，改动风险最高
4. 若转做容器方案，本文档之外基本可以另起炉灶

### 关键教训

- **native 日志不进 FPA 日志文件**。`__android_log_print` 只到 logcat，要看到必须走 JNI 回调或 Java 侧自检。
- **改前先验证假设**。曾连续多轮修改「签名替换」代码，结果 `PackageInfo` 里 `signatures`/`signingInfo` 全是 null（应用根本没请求签名），所有改动作用在空对象上。后来加了 `hadSig=`/`hadInfo=` 日志才发现。
- **免 root 装补丁必须先卸载原版**，任何依赖「读取已安装原版信息」的方案都不成立。

## 八、致谢与来源

- 原始 FPA：`fun.fpa`（GPL-3.0）
- 过签参考：[xpatch-manager](https://github.com/xunyyds/xpatch-manager) — 默认签名材料、`plt_redirect.cpp`、A17 适配思路
- 过签参考：[NPatch](https://github.com/7723mod/NPatch) — 档位分级语义
- 内置默认签名来自 xpatch-manager `app/src/main/assets/xp/sign/fpa/`
