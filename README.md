# FPA

[![Latest Release](https://img.shields.io/github/v/release/crushAV/FPA-Android17?label=release&color=2ea44f)](https://github.com/crushAV/FPA-Android17/releases/latest)
[![Download APK](https://img.shields.io/badge/download-APK-2ea44f)](https://github.com/crushAV/FPA-Android17/releases/latest)
[![Android](https://img.shields.io/badge/Android-17%20(API%2037)-3DDC84?logo=android&logoColor=white)](#)
[![Build APK](https://github.com/crushAV/FPA-Android17/actions/workflows/build.yml/badge.svg)](https://github.com/crushAV/FPA-Android17/actions/workflows/build.yml)

 FPA 免root xposed框架
开源仅供参考,BUG反馈请移步FunBox群组
 https://t.me/QToolC

## 下载

最新版在 [Releases](https://github.com/crushAV/FPA-Android17/releases/latest) 页面，直接下载 `FPA-<版本>-android17-fixed.apk` 即可安装。

> 仅支持 arm64-v8a（minSdk 32 / targetSdk 37）。签名证书与官方旧版不同，覆盖安装前请先卸载旧版。变更记录见 [CHANGELOG.md](./CHANGELOG.md)。

详细编译与打包说明见 [BUILD.md](./BUILD.md)。

---

## 二次开发说明（FPA-Android17）

本仓库基于 [fun.fpa](https://github.com/fun-fpa/FPAPublic) 二次开发，主要面向 Android 17（API 37）。原版仅支持单一过签方案，本分支在此基础上完成了 Android 17 适配、多过签引擎与打包链路的修正。

### 与上游的主要差异

**Android 17 适配**
- native 层在 `sdk_int >= 37` 时跳过 ART 内部 hook（`ClassLinker`、`Class::SetStatus`、JIT），只保留 `ArtMethod` 入口替换
- `BaseDexClassLoader` 内存构造器已被移除，`FPAClassLoader` 改为组合 `InMemoryDexClassLoader`
- 符号缺失时降级而非让 `JNI_OnLoad` 返回 `JNI_ERR`

**四套过签引擎**（引擎间互斥，每次只启用一个）

| 引擎 | 档位 | native 实现 |
| --- | --- | --- |
| FPA（默认） | 0 none / 1 seccomp / 2 hook / 3 mix | 沿用原版 `sign_bypass.cpp`、`sign_bypass_mix.cpp` |
| NPatch | 0 关闭 / 1 basic / 2 high / 3 extreme / 4 seccomp | `np_io_redirect.cpp`：libc open/openat/fopen + stat 系列大小伪装 |
| XPatch | 1 seccomp / 2 dobby / 3 mix / 4 plt | `xp_plt_redirect.cpp`：ELF 动态段 GOT/PLT 槽改写 |
| GOTBinder | 单档位 | `got_binder.cpp`：mix 档的修复版，seccomp + 安全的 binder 原位改写 |

GOTBinder 与 FPA mix 档能力一致，区别只在 binder 应答的改写方式。mix 档替换
`data.ptr.buffer` 指针，而该地址属于应用自己的 binder mmap 区，框架与驱动都按
它归还 buffer，换掉后 `BC_FREE_BUFFER` 会让驱动找不到对应 buffer 而崩溃。
GOTBinder 改为只写缓冲区内容、不动指针与长度，最坏情况是不生效，不会崩。
详见 [docs/GOTBinder.md](./docs/GOTBinder.md)。

各引擎的档位编号含义独立，由产物内 `fpa/config.json` 的 `bypass_sign_engine` 与 `bypass_sign_type` 两个字段决定。旧产物缺少 `bypass_sign_engine` 时按 0（FPA）处理。

**签名替换链路**
- `SigningInfo` 是不可变对象，原代码修改的是数组副本，已改为用公开构造器重建
- 空签名时新建 `SigningInfo`，历史签名与当前保持一致
- 补齐 `getInstallSourceInfo` 的 `mInitiatingPackageSigningInfo`

**打包链路**
- 逐条复制原包条目时保持原有存储方式；`resources.arsc` 保持 STORED 并 4 字节对齐（Android R+ 安装硬性要求）
- 重签时保留 APK Signing Block 中的渠道块（`0x71777777` / `0x71777775`）
- `zipalign` 使用 `-P 16`，满足 16 KB 页设备要求

**界面**
- 5.2 起主界面使用 Miuix Compose 重写，底部导航为基于 AndroidLiquidGlass（Backdrop）的悬浮液态玻璃栏，支持实时模糊与折射
- 四栏结构：应用 / 工具 / 外观 / 关于；支持浅色、深色、跟随系统与 Monet 动态配色
- 日志查看支持清空、导出、选择日志来源

### 关于「保留已有过签」

本分支已移除上游的实验引擎与「保留已有过签」档位。该档位不做任何 native 重定向，对存在 native 签名校验的应用无效；需要保留其他工具过签链路的场景请直接使用那些工具。

### 已知限制

- 部分应用（尤其是自带 native 签名校验的安全 SDK）可能无法通过过签，这是客户端侧方案的能力边界
- 大体积 APK（>500 MB）打包后体积接近翻倍，因为需要内嵌未修改的原包供 IO 重定向使用

---

## Gradle 打包

现在完整编译与打包流程已经整合到根工程，可直接在项目根目录执行：

### 生成未签名 APK

```powershell
.\gradlew.bat packageFpaReleaseUnsigned
```

输出文件默认位于：`release/~FPAApp-unsigned.Apk`

### 生成签名 APK

仓库不附带任何签名密钥与本地配置，请自行准备 keystore：

```powershell
.\gradlew.bat packageFpaRelease -PfpaKeystore=<path-to-keystore> -PfpaKeyAlias=<alias> -PfpaKeyPassword=<password>
```

输出文件默认位于：`release/~FPAApp.Apk`

应用内的默认签名已移除，请在应用内导入自己的 jks 后再使用重打包签名功能。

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

## 构建工具

仓库不附带 `android.jar`、`d8.jar`、`apksigner.jar`、`zipalign.exe` 等第三方构建工具。请通过上面的 `-Pfpa.tools.*` 属性指向本机 Android SDK 中的对应文件，或自行放置到工程根目录。
