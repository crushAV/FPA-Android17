# FPA 编译说明

本文说明如何从源码编译并打包 FPA。项目使用 Gradle 构建，Android 端为多模块工程，最终会由根工程的打包任务把各模块产物重新组装成完整 APK。

## 环境要求

- JDK 21（AGP 9 / Gradle 9.9 要求 JDK 17 以上）
- Android SDK
  - `compileSdkVersion`：37（全部模块）
  - `minSdkVersion`：**32（Android 12）**；`targetSdkVersion`：37

> **minSdk 下限依据**：实测 29 / 26 也能编译，但运行时能力卡在下面这几项，因此定为 API 32：
>
> | 能力 | 位置 | 实际要求 |
> | --- | --- | --- |
> | `seccomp` + `SECCOMP_RET_USER_NOTIF` | `sign_bypass.cpp`、`sign_bypass_mix.cpp` | Android 11（API 30）+ |
> | `SECCOMP_IOCTL_NOTIF_ADDFD` | `sign_bypass_mix.cpp` | Android 12（API 31）+ |
> | `InMemoryDexClassLoader` | `FPAClassLoader`、`ModuleLoader` | API 26+ |
> | `appComponentFactory` 注入 | `AppPatchHandler`、`AppEntry` | API 28+ |
> | `SigningInfo` / `PackageInfo(Parcel)` | `PMSignBypass` | API 28+ |
>
> 注意：ART 内部 hook 在 `sdk_int >= 37` 时会被跳过，API 32–36 上这些 hook 会重新启用，
> 而它们只在 Android 17 上验证过。低版本真机行为需单独回归。
  - NDK：`28.2.13676358`
  - CMake：`4.1.2`
- 可访问 Maven Central、Google Maven 与 JitPack 的网络环境

> 如果本机只安装了其它 3.30.x 版本的 CMake，可以通过 `-PfpaCmakeVersion=3.30.5` 覆盖 lsplant 使用的 CMake 版本。

### 配置 Android SDK

请在本机设置 Android SDK 路径，二选一：

1. 设置环境变量 `ANDROID_HOME` 或 `ANDROID_SDK_ROOT`。
2. 在工程根目录创建 `local.properties`（该文件已被 `.gitignore` 忽略，不会提交）：

```properties
sdk.dir=/path/to/Android/Sdk
```

Windows 下路径写成：

```properties
sdk.dir=C\:\\Android\\Sdk
```

## 构建未签名 APK

在工程根目录执行：

```bash
# Linux / macOS
./gradlew packageFpaReleaseUnsigned

# Windows
gradlew.bat packageFpaReleaseUnsigned
```

默认输出：

```text
release/~FPAApp-unsigned.Apk
```

## 构建签名 APK

### 使用自己的签名

```bash
./gradlew packageFpaRelease \
  -PfpaKeystore=/path/to/your-keystore.jks \
  -PfpaKeyAlias=your-alias \
  -PfpaKeyPassword=your-password
```

Windows 下：

```powershell
.\gradlew.bat packageFpaRelease -PfpaKeystore=C:\path\your-keystore.jks -PfpaKeyAlias=your-alias -PfpaKeyPassword=your-password
```

也可以把配置写进 `gradle.properties`（注意不要提交真实密码）：

```properties
fpa.signing.keystore=/path/to/your-keystore.jks
fpa.signing.alias=your-alias
fpa.signing.password=your-password
```

### 未配置签名时使用内置的 FPA 默认签名

当没有提供完整的 `keystore`、`alias`、`password` 时，打包任务会自动使用仓库内置的 FPA 默认签名：

- 文件：`gradle/fpa_default.p12`（PKCS12）
- 别名：`fpa`
- 密码：`12345678`
- 证书：`CN=FPA, O=FunProject, C=GL`，SHA-256 `cbb0937ec5aea626ece338e40ea14c0c64e3cda3fab97cf9fc5d9e7376ec5ebd`

该证书材料取自 xpatch-manager 的 `assets/xp/sign/fpa`，与 FPA 官方默认签名一致，因此打过补丁的应用在其它 FPA 环境之间可以互相覆盖安装。

同一个密钥库也会随管理器 APK 打入 `assets/fpa_default.p12`，首次启动时释放到私有目录并登记到签名列表，
这样不导入任何 jks 也能直接使用界面的重打包签名功能。

默认输出：

```text
release/~FPAApp.Apk
```

## 运行时签名校验

`libfpacore.so` 在编译时会把当前签名配置的**证书 SHA-256** 写入二进制。目标 App 启动时会校验已安装的 `fun.fpa` 管理器签名证书，不一致会直接终止进程。

因此：

- 构建时使用的签名配置必须与最终安装的 FPA 管理器签名一致。
- 不要构建完成后再用其它 key 重新签名，否则目标 App 启动会失败。
- 使用内置默认签名构建时，会自动写入该证书指纹；使用自定义签名时，会自动写入对应证书指纹，无需手动修改任何常量。

## 打包工具

仓库不附带 `android.jar`、`d8.jar`、`apksigner.jar`、`zipalign.exe` 等第三方构建工具。打包前请通过以下属性指向本机 Android SDK 中的对应文件：

- `-Pfpa.tools.d8=...` 或 `-PfpaD8=...`
- `-Pfpa.tools.androidJar=...` 或 `-PfpaAndroidJar=...`
- `-Pfpa.tools.zipalign=...` 或 `-PfpaZipalign=...`
- `-Pfpa.tools.apksigner=...` 或 `-PfpaApksigner=...`

也可以直接把这些文件放到工程根目录（文件名保持 `d8.jar`、`android.jar`、`zipalign.exe`、`apksigner.jar`），它们已被 `.gitignore` 忽略。

## 校验打包内容

```bash
./gradlew verifyFpaPackaging
```

该任务会检查最终 APK 是否包含运行所需的 `extra/*.dex` 与 `extra/*.so`。

## 清理构建产物

```bash
./gradlew clean
rm -rf release
```

Windows 下删除 `release` 目录即可。

## 常见问题

### 提示缺少工具文件

说明没有找到 `d8.jar`、`android.jar`、`zipalign.exe` 或 `apksigner.jar`。请通过 `-Pfpa.tools.*` 指定路径，或按上一节放到工程根目录。

### 找不到 Android SDK

请设置 `ANDROID_HOME`，或创建 `local.properties` 并填写 `sdk.dir`。

### 签名后应用提示「调试版本」

该提示只在 `FPA_DEBUG_SIGNING` 为真时出现，当前构建固定使用内置默认签名，不再触发。
如需用自己的证书发布，传入完整的 `-PfpaKeystore`、`-PfpaKeyAlias`、`-PfpaKeyPassword` 重新打包即可。

## Android 17 适配说明

本仓库只面向 Android 17（API 37），不再提供更低版本的兼容分支。

### 原生层（hook/lsplant、hook/lsplantnoline）

Android 17 的 `libart` 删掉了 `ClassLinker` 的 `FixupStaticTrampolines`、`RegisterNative` 系列符号，
并且 `Class::SetStatus` 与 JIT 相关内部 hook 的语义变化会在类链接阶段破坏 ART 状态。
`hook/lsplant` 与 `hook/lsplantnoline` 都在 `sdk_int >= 37` 时跳过这些 ART 内部 hook，
只保留 `ArtMethod` 入口替换所需的部分；`ScopedSuspendAll`、`ScopedGCCriticalSection`、
`Thread::CurrentFromGdb`、`Runtime::SetJavaDebuggable` 等符号缺失时改为降级而不是让
`JNI_OnLoad` 返回 `JNI_ERR`。

### Java 运行时（core/core、core/loader）

`dalvik.system.BaseDexClassLoader` 的内存构造器与 `DexFile(ByteBuffer[], ClassLoader, ...)`
在 Android 17 上不再可用，`InMemoryDexClassLoader` 已是 final：

- `FPAClassLoader` 改为组合一个 `InMemoryDexClassLoader`，不再继承隐藏的 `BaseDexClassLoader`；
- 模块加载改为 `PathClassLoader(模块 APK)` + 父级 `InMemoryDexClassLoader(wrapper dex)` 的三层结构，
  wrapper 不再通过反射改写 `dexElements` 注入；
- file provider dex 注入同样改为先建内存加载器，再拼接 `dexElements`。

### 打包

`zipalign` 改用 `-P 16`，保证 `extractNativeLibs="false"` 时的 `.so` 在 16 KB 页设备上对齐。

## 过签引擎

配置页的「过签方案」上方新增「过签引擎」选择，默认是 FPA，行为与之前完全一致。
三套引擎的档位编号含义不同，由产物内 `fpa/config.json` 的 `bypass_sign_engine` 与
`bypass_sign_type` 两个字段共同决定。

| 引擎 | 档位 | native 实现 |
| --- | --- | --- |
| FPA（0，默认） | 0 none / 1 seccomp / 2 hook / 3 mix | `sign_bypass.cpp`、`sign_bypass_mix.cpp` 原有的 seccomp、Dobby、binder 三套 |
| NPatch（1） | 0 关闭 / 1 basic / 2 high / 3 extreme / 4 seccomp | `np_io_redirect.cpp`：open/openat/fopen 重定向 + stat/lstat/fstatat/statx 大小伪装 |
| XPatch（2） | 1 seccomp / 2 dobby / 3 mix / 4 plt | `xp_plt_redirect.cpp`：解析 ELF 动态段改写 GOT/PLT 槽，覆盖不经 libc 包装层的内联 svc 调用 |

### 与来源项目的对应关系

- NPatch 引擎对齐其 `SIGBYPASS_BASIC/HIGH/EXTREME/SECCOMP` 分级：Basic 做 Java IO 重定向，
  High 补 `getApplicationInfo` 与 `PackageParser.generatePackageInfo`，Extreme 覆盖
  `PackageInfo(Parcel)`，Seccomp 档换用带 stat 伪装的原生重定向。NPatch 自身的 native 层
  深度依赖其 LSPosed 风格运行时，无法直接链接，因此 native 侧按同样的能力边界重写。
- XPatch 引擎对齐其 `LevelOne/LevelTwo/Mix/LevelPlt` 四档。`plt` 档的 GOT 槽扫描与改写
  移植自其 `plt_redirect.cpp`，只依赖 libc 与 `dl_iterate_phdr`，可直接编入 `libfpacore.so`。

### 兼容性

旧补丁产物没有 `bypass_sign_engine` 字段，加载时按 0（FPA）处理；档位超出所选引擎
支持范围时会收敛到 `seccomp`，避免跨引擎切换后残留非法值。

### 保留已有过签（档位 5）

目标应用如果已经被其它框架（LSPatch / NPatch / 自研壳）过签，选这个档位可以只注入 hook、
不额外做过签重定向：

- 不安装任何 seccomp / Dobby / GOT 重定向，只保留 Java 层对 `PackageManager` 返回值的签名填充；
- `AppStubLoader` 在 FPA 初始化完成后，把 `ApplicationInfo.appComponentFactory` 还原成
  目标应用原本声明的工厂（记录在 `fpa/config.json` 的 `app_component_name`），
  系统随后会实例化那个工厂，由它继续完成自己的过签与加载流程；
- 该档位跨引擎通用，切换过签引擎时不会被收敛掉。

注意：产物仍然要用 keystore 重签才能安装（改动 APK 内容后原签名必然失效），
因此这只保证「不破坏目标应用已有的过签层」，不会保留原包自身的证书。

## 界面改动记录

- 主列表由 `ScrollView` + 逐个 `addView` 改为 `RecyclerView`。适配器直接继承
  `RecyclerView.Adapter`（不用 `ListAdapter`）：release 构建开启 R8 后，
  `ListAdapter`/`DiffUtil` 的提交通路会被整体优化掉，`submitList` 调用点消失导致列表恒空。
- 四个堆叠的悬浮按钮改为「主 FAB（添加应用）+ 更多面板（签名 / 仓库 / 用户管理）」。
- 字号、圆角、间距统一到 `res/values/dimens.xml` 的设计 token：
  6 档字号、3 档圆角（卡片 20dp / 元素 12dp / 全圆角）、4dp 栅格的 5 档间距。
- 水印由每次重绘的文本双循环改为预渲染 `Bitmap` + `BitmapShader` 平铺，字号改用 dp 换算。
- 新增列表空状态；Shizuku 状态徽章改为 ripple 背景，明确可点击。
