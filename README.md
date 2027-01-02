<p align="center">
  <img src="./docs/assets/banner.png" alt="FPA · Android 17" width="100%">
</p>

<h1 align="center">FPA</h1>

<p align="center"><b>免 root 的 Xposed 框架 · Android 17 适配 · 四套过签引擎</b></p>

[![Latest Release](https://img.shields.io/github/v/release/crushAV/FPA-Android17?label=release&color=2ea44f)](https://github.com/crushAV/FPA-Android17/releases/latest)
[![Download APK](https://img.shields.io/badge/download-APK-2ea44f)](https://github.com/crushAV/FPA-Android17/releases/latest)
[![Android](https://img.shields.io/badge/Android-17%20(API%2037)-3DDC84?logo=android&logoColor=white)](#)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?logo=kotlin&logoColor=white)](#)
[![Compose](https://img.shields.io/badge/UI-Miuix%20Compose-4285F4?logo=jetpackcompose&logoColor=white)](#)
[![License](https://img.shields.io/github/license/crushAV/FPA-Android17?label=license&color=blue)](./LICENSE.txt)
[![Build APK](https://github.com/crushAV/FPA-Android17/actions/workflows/build.yml/badge.svg)](https://github.com/crushAV/FPA-Android17/actions/workflows/build.yml)

**FPA 免 root 的 Xposed 框架。** 开源仅供参考，BUG 反馈请移步 FunBox 群组：<https://t.me/QToolC>

当前版本 **6.2.2**（versionCode 79）：6.2.1 日志确认 `kill` 被伪成功后壳继续执行 `BRK`，随后调用 libc `abort()`，由于 `rt_tgsigqueueinfo` 也被伪成功，`abort()` 走到 `_exit(127)`。本版用 Dobby 接管 libc `abort` 入口使其直接返回并记录调用方 `AbortHookDiag`，同时保留 `AbortDiag` 与信号投递拦截。本版新增 `AbortDiag` 记录 `SIGABRT` 的 `si_code/sender/PC/LR` 并吞掉前 5 次，同时拦截 `rt_sigqueueinfo/rt_tgsigqueueinfo/pidfd_send_signal` 等替代自杀 syscall，隐藏 `SIGABRT` handler，按基线恢复 `NoNewPrivs/TracerPid`，`TraceDiag` 增加线程 tid 并扩到 160 条。

<p align="center">
  <a href="#下载与安装">下载安装</a> ·
  <a href="#界面">界面</a> ·
  <a href="#二次开发说明fpa-android17">二次开发</a> ·
  <a href="#gradle-打包">打包</a> ·
  <a href="./CHANGELOG.md">更新日志</a>
</p>

## 下载与安装

最新版见 [Releases](https://github.com/crushAV/FPA-Android17/releases/latest)，直接下载 `FPA-<版本>-android17.apk` 安装。

- 仅提供 **arm64-v8a** 构建；`minSdk 32`（Android 12）起可安装，针对 `targetSdk 37`（Android 17）适配
- 签名证书与官方旧版不同，**覆盖安装前请先卸载旧版**，否则会报签名冲突
- Release 只提供 APK，源码归档由 GitHub 自动生成（`archive/refs/tags/<版本>.zip`、`.tar.gz`），不额外提供校验文件
- 变更记录见 [CHANGELOG.md](./CHANGELOG.md)，编译细节见 [BUILD.md](./BUILD.md)

---

## 界面

应用全部页面（主界面 + 各二级页）都是 Compose + Miuix 实现，共用 `FpaPageTheme` / `FpaPage` / `FpaSheet` / `FpaLoading` 骨架。主界面四个标签页：

| 页面 | 内容 |
| --- | --- |
| 应用 | 已 Patch 应用列表、搜索、添加应用（APK / 系统文件选择）、模块作用域、长按执行 DexOpt / 查看日志 / 重新 Patch |
| 工具 | 模块仓库、签名管理、多用户管理、所有文件访问权限、Shizuku 授权与服务状态、日志入口 |
| 外观 | 主题模式（跟随系统 / 浅色 / 深色）、6 档强调色、Monet 动态取色、液态玻璃三档强度、底栏标签开关、界面密度（紧凑 / 标准 / 舒适）、触感反馈、实时预览卡与一键恢复默认 |
| 关于 | 版本与构建信息、作者、官方社区、开源许可「公告」弹窗 |

- 底栏是基于 **AndroidLiquidGlass（Backdrop）** 的悬浮胶囊：内容层由 `layerBackdrop` 录制，底栏用 `drawBackdrop` 在胶囊内实时绘制模糊、折射、高光与阴影，列表与卡片会从玻璃下方穿过并被模糊；支持按下放大与拖动换栏
- 组件与配色来自 **Miuix**，深浅色切换时状态栏图标自动反向
- 外观走 `LocalAccentColor` / `LocalUiSpacing` 两个 CompositionLocal：强调色与间距由设置统一注入，页面不再写死数值，玻璃强度直接改底栏的模糊与折射半径
- 设置类页面共用 `fpa/ui/components` 里的 `SectionHeader` / `SettingsCard` / `ChoiceRow` / `SwitchRow` / `SegmentedControl` / `ColorSwatch` / `AppearancePreview`
- 边到边显示：状态栏、刘海、手势条统一走 `WindowInsets` 安全区
- 二级页面（同样读取外观设置：强调色 / 密度 / 深浅色）：

| 页面 | 说明 |
| --- | --- |
| 模块仓库 | 搜索、默认 / 更新时间排序、按适用应用筛选、模块卡片与适用应用列表 |
| 模块详情 | 模块信息（WebView 渲染 readme）与模块下载两个页签，版本卡片 + Markwon 渲染更新说明，文件下载安装 / 浏览器下载 |
| Patch 配置 | Hook 核心、过签引擎与档位、重打包签名与预置官方 APK、打包版本号、高级选项、独立模式与内置模块；进度浮层内嵌阶段列表、安装 / 复制到 Download |
| 签名管理 | 内置 / 自定义签名列表，增删改自定义签名 |
| 应用选择 | 搜索已安装应用，点击直接进入 Patch 配置 |
| 模块作用域 | 为指定应用勾选模块、切换模块 API 版本、跳转模块设置页 |
| 多用户管理 | 模块 / App 两个页签，展示各用户安装情况并补装到其它用户（Shizuku） |
| 日志查看 | 来源切换、分页加载更早日志、展开 / 收起单条、复制全部 / 导出分享 / 清空 |

- 实现细节见 [docs/UI_5.3.md](./docs/UI_5.3.md)（5.4 补充见文末，5.2 的玻璃底栏说明见 [docs/UI_5.2.md](./docs/UI_5.2.md)）

---

## 二次开发说明（FPA-Android17）

本仓库的上游是 [wxichen / FPA-Android17](https://github.com/wxichen/FPA-Android17)（在 [fun.fpa / FPAPublic](https://github.com/fun-fpa/FPAPublic) 基础上完成 Android 17 适配），本分支继续面向 Android 17（API 37）维护，并叠加了多过签引擎、打包链路修正与 Compose 界面重构。

### Android 17 适配

- native 层在 `sdk_int >= 37` 时跳过 ART 内部 hook（`ClassLinker`、`Class::SetStatus`、JIT），只保留 `ArtMethod` 入口替换，并在替换后做入口回读影子校验
- `BaseDexClassLoader` 内存构造器已被移除，`FPAClassLoader` 改为组合 `InMemoryDexClassLoader`，带重入保护、来源追踪与 dex buffer 生命周期管理
- 符号缺失/能力自检失败时记录结构化错误码并降级，不再让 `JNI_OnLoad` 返回 `JNI_ERR`；`SignBypass` 通过引擎插件注册表（`BypassEngineRegistry`）加载
- `targetSdk 37` 无锁 `MessageQueue`：FPA 不 Hook `MessageQueue`；启动时只读探测私有字段可访问性并记录 `FPADiag` 的 `message_queue_probe` 事件，模块开发者不要依赖 `mQueue` / `mMessages` / `mBlocked` 等私有成员
- 大屏/折叠屏：应用内 `FpaPage` / `FpaSheet` 内容最大宽度 840dp 居中；修补时检测目标应用 `targetSdk >= 37` 及 Manifest 的 `screenOrientation` / `resizeableActivity` / `min|maxAspectRatio` opt-out 并在修补日志/配置页提示；FPA 自身 Manifest 不设置这些 opt-out
- 预测性返回：系统跨 Activity 转场（`overrideActivityTransition`）与页内 `PredictiveBackHandler`/`BackHandler` 分层协作；主界面非首页标签支持跟手返回首页；`FpaSheet`、签名编辑浮层、退出确认与 Patch 进行中状态均正确拦截/放行，不穿透宿主 Activity
- 打包产物满足 16 KB 页设备要求（`zipalign -P 16` + `tools/verify_apk_integrity.py` 校验所有 `.so` 的 ELF64 PT_LOAD 16KB 对齐）

### 四套过签引擎

引擎之间互斥，每次只启用一个。产物内由 `fpa/config.json` 的 `bypass_sign_engine`（引擎）与 `bypass_sign_type`（档位）决定；旧产物缺少 `bypass_sign_engine` 时按 `0`（FPA）处理。各引擎的档位编号含义相互独立。

| 引擎 | 档位 | native 实现 |
| --- | --- | --- |
| FPA（默认） | 0 none / 1 seccomp / 2 hook / 3 mix / 5 strong | `sign_bypass.cpp`、`sign_bypass_mix.cpp`；strong 组合 mix seccomp 与原地 binder 改写，并自动启用完整 Java 校验覆盖 |
| NPatch | 0 关闭 / 1 basic / 2 high / 3 extreme / 4 seccomp | `np_io_redirect.cpp`：libc open/openat/fopen + stat 系列大小伪装 |
| XPatch | 1 seccomp / 2 dobby / 3 mix / 4 plt | `xp_plt_redirect.cpp`：ELF 动态段 GOT/PLT 槽改写 |
| GOTBinder | 单档位 | `got_binder.cpp`：mix 档的修复版，seccomp + 安全的 binder 原位改写 |

GOTBinder 与 FPA 的 mix 档能力一致，区别只在 binder 应答的改写方式：mix 档替换 `data.ptr.buffer` 指针，而该地址属于应用自己的 binder mmap 区，框架与驱动都按它归还 buffer，换掉后 `BC_FREE_BUFFER` 会让驱动找不到对应 buffer 而崩溃；GOTBinder 只写缓冲区内容、不动指针与长度，最坏情况是不生效，不会崩。详见 [docs/GOTBinder.md](./docs/GOTBinder.md)。

### 签名替换链路

- `SignatureSnapshot`（v1）在启动时一次性捕获官方当前签名、历史签名与 SHA-256/SHA-1/MD5，后续 `PackageInfo` / `SigningInfo` / `getInstallSourceInfo` / `getPackageArchiveInfo` / `MessageDigest` / `hasSigningCertificate` / `checkSignatures` 全部从快照读取
- 过签增强模式 `bypass_sign_enhance_mode` 默认 `auto`：strong / GOTBinder 自动启用完整覆盖（含按包过滤的 `getPackageInfo`），mix / extreme 档启用摘要与 InstallSourceInfo，其余档只保留基础 hook；也可用 `on` / `off` 强制开关
- `SigningInfo` 是不可变对象，原代码修改的是数组副本，已改为用公开构造器重建
- 空签名时新建 `SigningInfo`，历史签名与当前保持一致
- 补齐 `getInstallSourceInfo` 的 `mInitiatingPackageSigningInfo`
- 结构化诊断事件统一写 logcat tag `FPADiag` 与 `_framework` 日志，可在崩溃前关联最近过签事件

### 打包链路

- 逐条复制原包条目时保持原有存储方式；`resources.arsc` 保持 STORED 并 4 字节对齐（Android R+ 安装硬性要求）
- 重签时保留 APK Signing Block 中的渠道块（`0x71777777` / `0x71777775`），打包完成后自动比对原包与产物并校验
- `zipalign` 使用 `-P 16`；CI 运行 `tools/verify_apk_integrity.py` 校验 `resources.arsc`、全部 `.so` 的 ELF64 PT_LOAD 16KB 对齐与 STORED 偏移、渠道块
- 引擎/档位可用语义别名（`seccomp_only` / `hook_only` / `mix` / `got_plt` / `binder_safe` 等）写入 `bypass_sign_alias`，打包阶段非法 engine+type 组合直接报错
- 上游基线与分支差异见 [UPSTREAM_DIFF.md](./UPSTREAM_DIFF.md)；冒烟回归矩阵见 `tools/smoke/`（4 类样例 + adb 自动安装/启动/存活/关键事件检查）

5.0 以来的运行时、过签与打包器缺陷修复清单见 [docs/BUGFIX_5.1.md](./docs/BUGFIX_5.1.md)。

### 关于「保留已有过签」

本分支已移除上游的实验引擎与「保留已有过签」档位。该档位不做任何 native 重定向，对存在 native 签名校验的应用无效；需要保留其他工具过签链路的场景请直接使用那些工具。

### 支持范围与已知不兼容

- 支持 Android 12（API 32）及以上，重点适配 Android 17（API 37）；仅提供 `arm64-v8a`
- 已知不兼容/高风险类型：强 native 签名校验/完整性校验的安全 SDK（如部分银行、支付、风控 SDK）可能仍检测到重签名；依赖 `MessageQueue` 私有字段或反射私有 ART 成员的模块在 Android 17 上可能失效，需按 `MessageQueueCompat` 事件降级；大体积 APK（>500 MB）打包后体积接近翻倍；64 位 only 设备外的 32 位环境不支持
- 大屏/折叠屏上，目标应用若仍依赖被 API 37 忽略的 `screenOrientation` / `resizeableActivity` / `maxAspectRatio` opt-out，可能出现布局异常（修补日志会提示）

---

## Gradle 打包

完整编译与打包流程已整合到根工程，在项目根目录执行即可（Windows 用 `gradlew.bat`，Linux/macOS 用 `./gradlew`）。

### 生成未签名 APK

```powershell
.\gradlew.bat packageFpaReleaseUnsigned
```

输出：`release/~FPAApp-unsigned.Apk`

### 生成签名 APK

仓库不附带可用签名密钥，请自备 keystore：

```powershell
.\gradlew.bat packageFpaRelease -PfpaKeystore=<path-to-keystore> -PfpaKeyAlias=<alias> -PfpaKeyPassword=<password>
```

输出：`release/~FPAApp.Apk`；CI 会把它改名为 `release/FPA-<versionName>-android17.apk`。

应用内不再内置默认签名，请在应用内导入自己的 jks 后再使用重打包签名功能。

### 可选属性

- `-Pfpa.signing.keystore=...` 或 `-PfpaKeystore=...`（必填，无默认值）
- `-Pfpa.output.signed=...` 或 `-PfpaOutput=...`
- `-Pfpa.output.unsigned=...` 或 `-PfpaUnsignedOutput=...`
- `-Pfpa.tools.d8=...` 或 `-PfpaD8=...`
- `-Pfpa.tools.androidJar=...` 或 `-PfpaAndroidJar=...`
- `-Pfpa.tools.zipalign=...` 或 `-PfpaZipalign=...`
- `-Pfpa.tools.apksigner=...` 或 `-PfpaApksigner=...`

### 校验打包内容

```powershell
.\gradlew.bat verifyFpaPackaging
```

## 构建工具与 CI

- 仓库不附带 `android.jar`、`d8.jar`、`apksigner.jar`、`zipalign` 等第三方构建工具，请用上面的 `-Pfpa.tools.*` 指向本机 Android SDK，或自行放到工程根目录
- 工具链：Gradle Wrapper 9.9.1、AGP 9.5.2、Kotlin 2.4.21；`android.builtInKotlin=false` 与 `android.newDsl=false` 用于兼容 Miuix / Backdrop 的 Kotlin 2.4 元数据
- AppManager 的 `compileSdk` 为 37.2（Compose 1.13 要求 ≥ 37.1，Backdrop 2.0.2 要求 ≥ 37.2），`targetSdk` 仍为 37
- `.github/workflows/build.yml`：push `main` 只构建并上传 artifact；push `v*` tag 会构建、校验签名证书并自动创建 Release，Release 说明取自 CHANGELOG 的当前与上一版本段落

## 开源许可与致谢

- 上游项目：[wxichen / FPA-Android17](https://github.com/wxichen/FPA-Android17)
- 参考项目：[NPatch](https://github.com/7723mod/NPatch) / [XPatch](https://github.com/xunyyds/xpatch-manager)
- 界面组件：[Miuix](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）
- 液态玻璃底栏：[AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0）与 [Shapes](https://github.com/Kyant0/AndroidLiquidGlass)（MIT）
- 本仓库代码遵循 [GPL-3.0](./LICENSE.txt)
