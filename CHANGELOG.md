# Changelog

## [6.2.4] - 2027-01-03

6.2.3 仍是 `SIGNALED status=7`：日志显示壳启动后立刻读取 `/proc/self/task/<监听线程tid>/comm`，而 `getdents64` 的目录识别没有命中，`HideDiag` 全程为空；随后壳按序触发 `kill(SIGKILL)`、`abort()`、多次 `CrashDiag`，并在 12 秒启动窗口结束后用 `rt_tgsigqueueinfo(SIGBUS)` 自杀。同时 6.2.3 对普通应用也全局拦截了致命自信号与 `exit_group`，导致非加固应用无法正常退出。

### 反检测与自杀链兜底

- **按名称无条件隐藏**：`getdents64` 代执行改为不依赖目录识别，扫描到 `/proc` 相关目录时直接剔除监听线程 tid、seccomp 通知 fd 与常驻 APK fd，并新增 `GetdentsDiag` / `HideDiag` 确认过滤生效
- **直接路径拦截**：`openat/openat2/newfstatat/faccessat/statx/readlinkat` 识别 `/proc/self|pid|thread-self/task/<监听tid>` 返回 `ENOENT`，识别 `/proc/.../fd/<私有fd>` 与 `fdinfo` 隐藏或伪装为 `/dev/null`，防止壳猜中 tid/fd 后绕过目录枚举直接读取
- **启动窗口延长至 120 秒**，故障接管上限提升到 96 次；绕过自家 seccomp 用原始 `rt_sigaction` 恢复旧 handler，消除反复 re-fault 的自锁循环
- **CrashBt 指针范围修正**：按 39 位用户地址空间识别代码指针，栈回溯不再为空

### 回归修复

- **按加固厂商门控**：仅对检测到 `ijiami/360/bangcle/tencent` 加固壳的应用启用信号接管、`abort` hook、`exit_group` 拦截与 `rt_sigaction` 保护；普通应用恢复系统默认信号与退出行为，修复 6.2.3 普通应用无法退出的问题
- 新增 `ShellGuardDiag`、`ListenerDiag` 诊断日志

### 版本

- 版本号更新为 6.2.4（versionCode 81）

## [6.2.3] - 2027-01-03

6.2.2 现场日志显示 `abort` hook 已成功拦下主线程（`AbortHookDiag caller=libc+0x84bcc`），但约 1 秒后壳工作线程（tid 30171/30230）先读取 `/proc/self/comm`、`/dev/null`，再通过 `rt_tgsigqueueinfo(self, SIGSEGV)` 并伴随真实缺页（`linker64+0xf0ee4`）自杀，进程以 `SIGNALED status=11` 结束。同时日志 seq=0 直接读取了监听线程的 `/proc/self/task/<tid>/comm`，确认壳会枚举线程做反调试。

### 反检测增强

- **隐藏监听线程**：新增 `getdents64` seccomp 代执行过滤，枚举 `/proc/self/task` 时剔除监听线程 tid；同时 `/proc/self/status` 的 `Threads:` 减 1 保持自洽
- **隐藏 FPA 常驻 fd**：枚举 `/proc/self/fd` 时剔除 seccomp 通知 fd 和常驻 APK fd
- 监听线程名改为标准大写 `Binder:<pid>_1`（6.2.2 为小写 `binder:`，不符合 Android Binder 线程池命名）

### 自杀链兜底与诊断

- **信号崩溃兜底**：启动窗口（12 秒）内接管 `SIGSEGV/SIGBUS/SIGILL/SIGFPE`，记录 `CrashDiag`（寄存器、故障地址、opcode、map、lr）与 `CrashBt`（fp 链 + 栈扫描候选返回地址）；同步故障跳过 4 字节继续执行，窗口结束后恢复原 handler 交还 ART/系统
- **拦截信号 disposition 改写**：窗口内拦截壳对上述故障信号的 `rt_sigaction` 查询/改写，隐藏常驻 handler 并防止被重置为 `SIG_DFL`
- **拦截 `exit_group` 兜底**：窗口内对 `exit_group` 伪成功并记录 `ExitBlockDiag`（含 status 与调用点 map）
- **AbortHookDiag 增强**：新增 `dladdr` 符号解析与栈返回地址扫描，定位 `libc+0x84bcc` 调用来源

### 版本

- 版本号更新为 6.2.3（versionCode 80）

## [6.2.2] - 2027-01-03

6.2.1 现场日志定位到完整终止链：`SignalDiag kill(9)` → `TrapDiag BRK(pc+4)` → `SignalDiag rt_tgsigqueueinfo(SIGABRT)` → `rt_sigaction(SIGABRT)` → 第二次 `rt_tgsigqueueinfo` → `ExitDiag reason=EXIT_SELF status=127`。即壳在 `BRK` 之后调用 libc `abort()`，而 6.2.1 拦截 `rt_tgsigqueueinfo` 并伪成功后，libc `abort()` 按实现走到 `_exit(127)`；同时 `SeccompDiag` 显示 `tsync=0`（`NEW_LISTENER|TSYNC` 内核返回 EINVAL，过滤器仅安装到调用线程）。

### 修复与诊断

- **拦截 libc `abort`**：在 pre-shell 安装阶段通过 Dobby 接管 `abort` 入口，记录调用方地址 `AbortHookDiag` 后直接返回，阻止进入 `raise→_exit(127)` 终止链
- 保留 `AbortDiag`（SIGABRT 处理器）与 `rt_sigqueueinfo/rt_tgsigqueueinfo/pidfd_send_signal` 拦截作为兜底
- 新增 `AbortHookDiag install` 日志便于确认 hook 是否安装成功
- **监听线程改名**：6.2.1 日志显示壳枚举了 seccomp 监听线程的 `/proc/self/task/<tid>/comm`，将监听线程名从 `binder:io_mon` 改为标准 Binder 线程池格式 `binder:<pid>_1`

### 版本

- 版本号更新为 6.2.2（versionCode 79）

## [6.2.1] - 2027-01-03

根据 6.2.0 现场日志：`BRK` 已成功跳过（`next=pc+4`），进程约 1.6 秒后收到 `SIGABRT (status=6)` 且无 `SignalDiag`，说明存在未覆盖的信号投递路径或外部/定时器触发。

### 诊断与修复

- **新增 `AbortDiag`**：为 `SIGABRT` 安装常驻处理器，记录 `si_code`、`si_pid`、`si_uid`、`PC`、`LR`、`si_addr` 并吞掉前 5 次（第 6 次退出避免真实 abort 死循环），同时拦截 `rt_sigaction(SIGABRT)` 查询/改写并隐藏 `SigCgt`
- **补全信号投递 syscall**：seccomp 过滤器新增 `rt_sigqueueinfo`、`rt_tgsigqueueinfo`、`pidfd_send_signal`，对自身致命信号同样伪成功并记录 `SignalDiag`
- **状态基线补全**：`NoNewPrivs` 按启动基线恢复（原先硬编码 0），`TracerPid` 强制归零
- **壳检查追踪增强**：`TraceDiag` 每条增加 `tid`、环形缓冲扩容到 160 条；新增 `SeccompDiag` 记录 `TSYNC` 是否成功，便于判断是否存在未受过滤的线程

### 版本

- 版本号更新为 6.2.1（versionCode 78）

## [6.2.0] - 2027-01-02

针对爱加密企业版在 `delegate.instantiateClassLoader` 阶段反复闪退，增加壳检查追踪并补强过签入口，同时包含未发布的 6.1.9 修复。

### 新增：壳检查追踪

- **`TraceDiag` 环形缓冲**：seccomp 监听线程记录 `openat/openat2/newfstatat/faccessat/faccessat2/readlinkat/statx` 的路径（含 `dirfd` 与相对路径解析结果），保留最近 96 条
- 在 `SIGTRAP` 陷阱与 `kill/tgkill/tkill` 致命信号拦截时把缓冲内容以 `TraceDiag` 写入 native 日志，直接暴露壳在退出前检查了哪些 APK / `/proc` / 状态文件

### 增强：过签入口

- **签名查询统一接管**：在标准增强档位额外 hook `PackageManager` / `ApplicationPackageManager` 上所有返回 `SigningInfo`、`SigningInfo[]`、`Signature[]` 的公开签名查询入口，包括 Android 17 新增的静态 `PackageManager.getVerifiedSigningInfo(String, int)`，统一用官方签名快照重建结果
- **ApplicationInfo 工厂恢复**：`PackageInfo` 签名替换时同步恢复 `applicationInfo.appComponentFactory`，覆盖直接 `getPackageInfo` 返回对象
- **隐藏原包路径**：`getPackageArchiveInfo(本包补丁路径)` 内部换读原包副本后，把结果 `applicationInfo.sourceDir/publicSourceDir` 还原为调用方传入的补丁包路径

### 修复（6.1.9 未发布内容）

- **推进 BRK 陷阱 PC**：arm64 的 `BRK` 异常保存的 PC 指向触发指令本身，`SIGTRAP`（`si_code=TRAP_BRKPT`）处理器中将 `ucontext.arm64.pc` 前移 4 字节越过 `BRK`，并在 `TrapDiag` 中记录 `pc/next`

### 版本

- 版本号更新为 6.2.0（versionCode 77）

## [6.1.9] - 2027-01-02

修复 6.1.8 的 `SIGTRAP` 处理器未跳过 `BRK` 指令导致同一 PC 反复重入陷阱的问题。

### 修复

- **推进 BRK 陷阱 PC**：arm64 的 `BRK` 异常保存的 PC 指向触发指令本身，6.1.8 直接返回导致同一 `BRK` 无限重入；6.1.9 在 `SIGTRAP`（`si_code=TRAP_BRKPT`）处理器中将 `ucontext.arm64.pc` 前移 4 字节越过 `BRK`，并在 `TrapDiag` 中记录 `pc/next`
- 延续 6.1.8 的 `SIGTRAP` 捕获、`SigCgt/SigIgn/SigBlk` 状态隐藏与 `rt_sigaction(SIGTRAP)` 拦截逻辑

### 版本

- 版本号更新为 6.1.9（versionCode 76）

## [6.1.8] - 2027-01-02

根据 6.1.7 现场 `SignalDiag` 结果继续封堵爱加密的双重自杀路径：`kill(SIGKILL)` 被拦截后壳改用 `BRK` 指令触发 `SIGTRAP` 终止进程。

### 修复与诊断

- **拦截 SIGKILL 后的 SIGTRAP**：新增常驻 `SIGTRAP` 信号处理器吞掉壳的 `BRK #0` 同步陷阱并记录 `TrapDiag`（PC、si_code、si_addr），使进程在 `kill(SIGKILL)` 被伪成功后不再被 `SIGTRAP` 杀死
- **隐藏信号处理痕迹**：`Seccomp` 之外同步按启动基线清洗 `/proc/self/status` 的 `SigCgt` / `SigIgn` / `SigBlk`；seccomp 新增 `rt_sigaction` 通知，拦截壳对 `SIGTRAP` disposition 的改写与查询（查询伪造为 `SIG_DFL`，改写伪成功但保持常驻 handler）
- **信号拦截补全**：致命信号列表加入 `SIGTRAP`，`kill`/`tgkill`/`tkill` 发送 `SIGTRAP` 时同样阻断

### 版本

- 版本号更新为 6.1.8（versionCode 75）

## [6.1.7] - 2027-01-02

针对爱加密企业版 `s.h.e.l.l.A.instantiateClassLoader` 阶段被 `SIGKILL` 强制终止的问题，新增信号级拦截与落盘诊断。

### 修复与诊断

- **拦截壳自自杀信号**：Strong/ Binder 引擎的 seccomp 过滤器新增 `kill`、`tgkill`、`tkill` 通知；当目标为当前进程且信号为 `SIGKILL`/`SIGABRT`/`SIGSEGV` 等致命信号时伪成功返回，阻止爱加密保护线程直接杀掉进程
- **信号调用点诊断**：native 监听线程将每次自自杀信号调用写入 FPA 日志文件 `SignalDiag`（调用线程 `comm`、信号编号、调用点 IP 及 `/proc/self/maps` 模块偏移），并同步写入 logcat；日志写入使用携带 `SECMAGIC` 的原始系统调用，避免监听线程自锁
- **日志路径桥接**：`core.so` 加载后把框架日志文件绝对路径传给 native 层，确保进程被强杀时诊断仍能落盘，供日志查看器读取

### 版本

- 版本号更新为 6.1.7（versionCode 74）

## [6.1.6] - 2027-01-02

日志查看器全量修复、全仓 UI 溢出适配、全局弹簧物理动效升级与爱加密企业版壳前重打包检测加固。

### 修复与改进

- **查看运行日志**：顶部操作区改用 `FlowRow` 自动换行，修复 English / 喵喵 下按钮被挤出屏幕；当前日志来源支持两行省略且仅在多来源时可切换；新增「刷新」按钮；来源加载、翻页、复制、分享、清空全部后台线程化并用 generation 校验防止切换来源或清空后旧线程写回；复制/分享/清空统一在操作前检查「所有文件访问权限」；固定导出缓存文件 `fpa-log-export.txt` 并通过 `ClipData` 授予分享 URI 权限；Activity 销毁时作废后台回调
- **日志读取健壮性**：`LogRepository` 使用严格文件名正则 `^logs(?:_(\d+))?\.log$`，兼容 BOM 行头，处理系统 provider 为空、目录不存在或 `listFiles` 失败等异常，避免误报清空成功
- **全仓 UI 溢出适配**：仓库页「按应用筛选」未激活时不再强制限制 96dp 并缩短三语文案，应用行 trailing 限制 110dp 单行省略；应用卡片标签行与关于页特性标签改用 `FlowRow`；底部导航与外观预览标签单行居中省略；应用/模块作用域/补丁配置嵌入页搜索清除按钮统一改为自适应 `TextButton`；Shizuku 状态条文本限制在剩余宽度内省略；关于页作者详情最多两行、`InfoRow` 标签/值按权重分配并支持两行省略；外观页颜色弹窗与全局提示/权限/用户服务弹窗按钮行改 `FlowRow`，RGB 数值按内容宽度右对齐；修补配置值行、模块推荐标签、日志来源等长文本增加行数与宽度约束
- **全局弹簧物理动效**：`FpaMotion` 新增 `TabSlideSpring`、`TabScaleSpring`、`SheetEnterSpring`、`SheetExitSpring`、`PageSlideSpring`、`BackCommitSpring`、`SegmentedSnapSpring`、`SplashRiseSpring`；首页四栏切换、返回提交、`FpaSheet` 整页/普通浮层开合与重开、加载遮罩退出、签名表单关闭、分段选择器指示块、启动页副标题上浮全部升级为可中断弹簧；透明度/颜色仍保留 tween，系统预测性返回跟手拖动保持线性
- **爱加密企业版壳前过签**：Strong 档壳前阶段安装 `ApplicationInfo` / `appComponentFactory` 恢复钩子，隐藏补丁工厂 `fpa.AppEntry`，避免企业壳在 `instantiateClassLoader` 或后续运行期查询清单工厂时判定为重打包；无 root 环境下新增退出原因诊断，在目标进程启动时通过 `ActivityManager.getHistoricalProcessExitReasons` 读取上次退出的原因、状态、PID、描述与 trace 并写入 FPA 日志；`AppEntry` / `AppStubLoader` 增加壳前初始化与 delegate 调用前后追踪日志

### 版本

- 版本号更新为 6.1.6（versionCode 73）

## [6.1.0] - 2027-01-02

筛选浮层过渡统一、爱加密壳前过签二次闪退修复、修补历史清空逻辑调整与全仓审计修复。

### 修复与改进

- **爱加密二次闪退**：6.0.1 已解决壳前阶段 `core.so` 加载时被 native 签名校验误杀的问题；本次修复后续 `s.h.e.l.l.A.instantiateClassLoader` 阶段的闪退根因——`SECCOMP_RET_USER_NOTIF` 的 `__NR_openat2` 分支此前只支持改写调用方路径缓冲区，对 `dirfd + base.apk` 这类相对路径因无法重写直接返回 `-EACCES`。新增 `openat2` 的 `SECCOMP_IOCTL_NOTIF_ADDFD` 重定向（从目标进程读取 `open_how` 标志并保留 `O_CLOEXEC`/`O_NONBLOCK`/`O_NOCTTY`/`O_PATH`，以只读 fd 重定向到原 APK），失败时才回退绝对路径改写，保持失败关闭语义
- **按适用应用筛选浮层过渡**：`FpaSheet` 新增可选 `pageSlide` 整页模式，筛选浮层启用：入场整页从右侧 320ms 滑入、底层列表左移 30% 让位；预测性返回跟手整页不透明右滑、不缩小不压染，底层页面随进度从 -30% 回位；返回提交、确认选择应用、清空筛选统一播放线性滑出动画并同步关闭
- **修补历史清空**：顶部操作从「清空缺失」（仅清理产物丢失记录）改为「清空历史」，新增确认弹窗，确认后删除全部修补历史目录与产物并校验删除结果，失败时保留记录并提示；同步更新简体中文、English 与 喵喵 文案
- **全仓审计**：修复 `PatchHistoryStore.clearAll` 删除失败仍返回成功的问题（校验目录是否真正移除后再重建）；核对全部 `R.string` 引用与三语字符串资源一致性、XML 合法性与 diff 格式

### 版本

- 版本号更新为 6.1.0（versionCode 72）

## [6.0.1] - 2027-01-02

修复 6.0.0 在爱加密企业加固应用壳前过签阶段 `core.so` 加载后立即闪退的问题。

### 修复

- 根因：加固壳前阶段（`AppStubLoader.preloadForShell`）不创建 `Context`，`core.so` 的 `JNI_OnLoad` 校验管理器签名时因 `AppEnv.appContext == null` 判定失败，随后安装 `SECCOMP_RET_KILL` 过滤器，导致进程在 `core.so` 加载后立刻被系统杀掉并反复重启
- 为 `AppEnv` 增加 `preShellActive` 阶段标记，在 `CoreEntry.preShellInit()` 进入壳前初始化前置位、`loadAppInPack()` 进入完整初始化前复位；native 的 `check_fpa_signature()` 在该阶段跳过需要 `Context` 的管理器签名查询
- 版本号更新为 6.0.1（versionCode 71）

## [6.0.0] - 2027-01-02

安全与稳定性加固版本：在 5.9.7 UI 架构/动效改造与爱加密两阶段壳前过签修复基础上，按代码分析报告取舍落地签名、桥接、仓库下载、备份与启动线程等安全加固，并完成全仓审计与发布前优化。

### 安全与完整性加固

- 内置签名改为「保留但可禁用」：签名管理页新增开关，关闭时清理内置签名配置与释放出的 jks 文件，重新启用时自动恢复；内置签名口令不再明文写入 `custom_jks/config.json`，旧版本明文口令字段会自动清理
- `FrameworkBridgeProvider` 调用方校验强化：要求调用方 APK 同时存在结构完整的 `fpa/config.json` 与 `fpa/pkg` 且包名一致，读取设体积上限，并增加按版本/更新时间/路径/大小/mtime 失效的 32 项 LRU 验证缓存
- `HttpUtils` 为文本/JSON 与下载响应增加 64MB / 512MB 大小上限（Content-Length 与流式累计双重检查），避免异常响应撑爆内存或磁盘
- 模块仓库下载增加客户端 best-effort 完整性校验：固定 HTTPS 仓库域名、路径片段安全校验与 URL 编码；服务端提供 `sha256` 时自动校验；校验 APK 包名与模块一致、必须已签名，并按模块首次记录签名证书指纹（TOFU）阻止证书变更；WebView 关闭文件/内容/DOM 存储访问
- 备份规则排除修补历史、上次修补状态、内置模块与仓库缓存；移除未使用的通知权限；AXML 字符串池拒绝 DOCTYPE/ENTITY 声明

### 稳定性与性能

- `FPAApp` 冷启动将 `fp.dex` 释放（版本号变更才复制、临时文件原子替换）与内置签名初始化移到后台单线程，打补丁前再等待初始化完成，避免主线程磁盘 I/O 与首屏卡顿
- `PatchConfigScreen` 签名列表改为 IO 线程加载，避免主线程读取签名配置；`PMUtils` 安装线程迁移到统一守护线程池；`DaemonServiceController` 为每个 Binder 只注册一次死亡监听并在替换/失效时解绑，刷新 Xposed 服务改走共享线程池
- 签名选择、签名配置解析、模块配置检查等读取增加体积上限，避免异常文件导致内存占用过高

### 构建与工程

- CI `android.yml` 对齐 `build.yml` 的工具链版本与 `platforms;android-37.2`，默认签名改为复制内置官方签名；`fpa-packaging.gradle` 在 `gradle/fpa_default.p12` 缺失时自动回退到内置 `fpa_app_signing.p12`
- 新增仓库路径/摘要策略单测 `RepoIntegrityPolicyTest`；同步更新版本号（versionCode 70 / versionName 6.0.0）与 README

## [5.9.7] - 2027-01-02

UI 架构与动效统一版本：引入 ViewModel + StateFlow 不可变状态快照、统一动效 token 与预测性返回实现，补齐有界图标缓存和 Baseline Profile 基础设施（按要求本轮仅本地提交，未推送 / 未构造 / 未发布）。

### 加固壳兼容

- 自动识别加固壳 `AppComponentFactory`（爱加密 `s.h.e.l.l.*`、360、梆梆、腾讯乐固、网易易盾、百度等），改为两阶段启动：在原工厂 `instantiateClassLoader` 前恢复原始工厂名并执行最小壳前过签（config、hook_core、core.so、Java/native 签名重定向），不创建 Context / 不替换 Instrumentation / 不加载模块；原工厂返回后再执行完整初始化，避免壳 native 自校验读到修补包或早期 Hook 干扰壳流程
- 重定向开启前预读并缓存补丁包内 `fpa/fp`、wrapper dex 与内置模块，修复提前开启 native 重定向后读不到补丁包条目的问题
- 增强 mix seccomp：支持 `openat/openat2/newfstatat/statx` 的 dirfd 相对路径解析（如 `openat(dirfd, "base.apk")`），绝对路径改写增加缓冲区长度保护，目标路径更长时保留 ADDFD 主路径并禁用不安全的路径改写回退

### UI 架构与动效

- 新增 `MainViewModel` / 不可变 `MainUiState`：首页应用列表、加载/刷新、搜索词、系统权限与主题设置统一收口到 `StateFlow`，`MainActivity` 通过 `collectAsStateWithLifecycle` 订阅；应用扫描、作用域同步与图标加载迁移到 `viewModelScope + Dispatchers.IO`，`AtomicBoolean` 防止重复刷新
- 新增 `FpaMotion` 语义 token：按预测性返回、四栏切换、浮层、启动页、加载遮罩、分段选择器与按压反馈拆分时长/曲线/变换系数，`fpaTween` 统一使用 `FpaEaseOut`；删除页面中散落的裸 `tween(数字)`，不把不同节奏强行合并为通用时长
- 新增 `rememberPredictiveBackProgress` 与 `fpaPredictiveBackDim/Transform`：首页非首屏 Tab、`FpaPage` 返回拦截、`FpaSheet` 与签名编辑浮层统一采用“跟手不透明位移/缩放 + 压染；松手提交动画；取消弹簧回弹”，关闭/动画期间吞掉重复返回，避免穿透宿主 Activity
- `GlassStyle.surfaceColor` 统一顶栏/玻璃胶囊底色；`FpaHaptics` 复用 Compose 自带触感并遵守外观设置触感开关，不新增 `VIBRATE` 权限或组合波形

### 图标缓存与转场

- 新增有界 `AppIconCache`（`LruCache` 64 项，128px）：键包含“包名#版本号”，避免应用升级换图标后命中旧 Bitmap；首页、应用选择、模块作用域、仓库列表、修补配置与多用户管理统一改用 `cachedAppIcon`
- 启动页读取最新 `loading` 状态避免不可变快照捕获旧值导致固定等待；`FpaSplashHost` 注释与实际约 610ms + 240ms 淡出对齐
- 首页搜索过滤改为以 `query/apps` 为 key 的 `remember`，避免不可变状态快照下 `derivedStateOf` 捕获旧对象；清除/输入统一走 `actions.updateQuery`
- 二级页面 XML 转场时长与 `FpaMotion.PAGE_OPEN / PAGE_CLOSE` 注释对齐，保留线性跟手插值；修正主题注释中“淡入”的不实描述

### 基础设施

- 升级 lifecycle 依赖至 `2.11.1`（`lifecycle-runtime-compose`、`lifecycle-viewmodel-compose`、`lifecycle-viewmodel-ktx`）
- 新增 `:baselineprofile` 模块与 `androidx.baselineprofile` 1.5.0 / `benchmark-macro-junit4` 1.5.0 依赖，提供首页冷启动 `BaselineProfileGenerator`（后续可扩展 Tab / 仓库 / 修补配置路径）
- 同步更新版本号（versionCode 69 / versionName 5.9.7）、README 与 Android 17 适配说明


## [5.9.6] - 2027-01-02

兼容性修复与体验增强版本：修复爱加密企业加固启动闪退与普通模式模块作用域失效，补齐 XPatch / NPatch 过签档位，完善模块仓库筛选搜索与首页补丁历史。

### 兼容性与过签

- 爱加密企业加固修复：纠正 `s.h.e.l.l.*` 被误判为 360 的问题，改为识别为 `ijiami`；`AppEntry` 对爱加密原工厂改为先完成 `instantiateClassLoader`，再加载 FPA core、Hook 与模块，避免 FPA 初始化抢在壳解壳/安装 ClassLoader 之前导致启动闪退
- 普通模式模块作用域修复：`ModuleLoader` 在 Android 11+ 包可见性导致 `getPackageInfo` 不可见时，改用“安装目录 `base.apk` 路径归属 + `getPackageArchiveInfo` 包名一致”校验已安装模块，保留 `files/fpa_modules` 私有白名单，不再整批拒绝已安装模块
- NPatch 档位对齐最新上游：Basic 补齐 Java IO/File 路径外观与原生 open 重定向；High 补齐原 AppComponentFactory 恢复、`getPackageArchiveInfo` / `getPackageInfo` / `getApplicationInfo` / `hasSigningCertificate` / `checkSignatures` 与安装来源/摘要外观；Extreme 叠加 `PackageInfo(Parcel/Creator)`、`ApplicationInfo(Parcel)` 与 raw svc 观察器；Seccomp 档使用纯 Seccomp-BPF + SIGSYS 并支持模块原生库加载后刷新范围；360 类壳使用 minimal native hook，32 位环境降级
- XPatch 档位对齐最新上游：新增 `none` 档（0），保留 seccomp / dobby / mix / plt 四档；补齐 Java 侧原工厂还原、APK 路径访问器、文件路径外观、签名摘要与安装来源钩子
- Native 新增 `enable_io_redirect_np_minimal` 与 `refresh_seccomp_module_ranges` 导出，并同步 `NativeCalls`、档位说明与三语文案

### 模块仓库与首页历史

- 模块仓库「按适用应用」筛选新增实时搜索框：按应用名 + 包名忽略大小写过滤，支持一键清除与无结果空态
- 首页右上角固定「添加应用」改为「刷新 + 修补历史」，添加应用移至右下角液态玻璃底栏上方的悬浮按钮并避开导航栏安全区
- 新增 `PatchHistoryStore` 与 `PatchHistoryScreen`：每次成功修补保存历史记录与产物副本（优先硬链接节省空间，最多 30 条 / 1 GiB，自动清理最旧记录），支持重新安装、分享、导出、删除、清空缺失记录与缺失状态提示

### 问题修复与优化

- 修正加固壳厂商识别、初始化失败降级日志与普通/独立模式模块路径处理
- 历史页导出复用 `LastPatchExport` 持久化 SAF 目录与默认输出目录逻辑；拆分 APK 历史支持解包后安装
- 同步更新版本号（versionCode 68 / versionName 5.9.6）、README 与 Android 17 适配文档

## [5.9.5] - 2027-01-02

过签稳定性与安全边界修复版本：收紧 Android 17 strong / GOTBinder 过签链路、启动降级与诊断，并加固桥接、模块加载、文件读取和临时目录隔离。

### 过签核心与 Native

- Android 17 `strong` 过签：`IPackageManager` transaction code 改为符号/版本表/动态探测三层兜底解析，新增 `transaction_codes`、`got_binder_match`、`got_binder_patch` 诊断并区分 degraded 状态
- GOTBinder 扩展 `getPackageInfoVersioned` 与 `checkUidSignatures`，`getPackageInfo` 应答复用 Java helper 原位回写；修复 libbinder 能力探测假阴性并记录加固壳入口指纹
- GOTBinder binder 应答改为线程内 LIFO 栈配对事务，避免 `BR_TRANSACTION_COMPLETE` 提前清栈并补全读写命令长度表
- 新增 `hasUidSigningCertificate`，按 AIDL 参数解析 UID 覆盖 `checkUidSignatures` / `hasUidSigningCertificate`；Java 侧支持原始 X.509 证书入参，隐藏字段回退 `HiddenApiBypass`
- `SigningInfo` 公钥改为从官方证书派生；摘要 hook 命中后重置 `MessageDigest`；`old_sign` 只记录当前 APK 实际签名者，不再混入密钥轮换历史证书
- `SignBypass` 校验引擎真实启用结果与能力，seccomp 不可用时明确禁用而非假装启用；启动初始化拆分为分阶段降级并记录失败诊断
- Native seccomp 重定向支持目标路径与源 APK inode 双重匹配、目标路径缓冲区过短保护与跳过诊断；补齐 binder/mix 重定向判定中的同类边界处理

### 安全与兼容性加固

- `FrameworkBridgeProvider` 仅向已打补丁的目标应用（base APK 含 `fpa/config.json`）返回真实 Binder，其它调用方返回 NoOp；保留自定义签名兼容，不增加 signature 权限
- `ModuleLoader` 增加模块路径白名单：仅允许已安装包真实 base APK 或私有目录 `files/fpa_modules/<包名>.apk`，并校验 canonical path
- `FPAInit` 分阶段捕获异常并记录 `stage_*` 诊断，局部失败按降级继续；补齐反射字段空检查并避免 `ExceptionInInitializerError`
- 启动时 native 库提取后强制只读并校验（避免 `UnsatisfiedLinkError`），内置模块解包失败可重试且只读校验失败拒绝加载
- 备份导入改为 4MB 流式读取；仓库索引网络与磁盘解压均设 64MB 上限；日志路径校验包名与 canonical 父目录
- `DocumentHelper` 禁止 DOCTYPE/ENTITY 并关闭外部实体与 XInclude；`FileProvider` 仅暴露应用私有 cache 目录；系统备份排除 `custom_jks` 与 `fp.dex`；移除未使用的前台服务权限
- Patch 预处理与 split 签名使用独立 `run_*` 缓存目录并清理过期目录，避免并行或重复 Patch 互相覆盖

### 工程卫生

- 删除 `FunLock`、`NamedRunningPool`、`PMHelper`、`SimpleDetect` 等无引用死代码
- 修复 `RandomUtils` 随机边界越界、`LayoutUtils` 废弃 API、`FPAApp.toast` 空 Context 风险、`Async` 静默吞异常；`fpa.cpp` 修复空指针 `stat` 与无效 `chmod` 调用
- 修复 `primary.prof` 路径误建目录、日志流未关闭、split 输入输出同路径截断等细节问题

## [5.9.0] - 2027-01-02

### 过签增强（Android 17）

- 新增 FPA 强档 `strong`（档位 5）：组合 mix seccomp 重定向与 GOTBinder 原地 binder 改写，避免旧 mix 替换 `data.ptr.buffer` 导致的崩溃，并在 Java 层按 `auto` 策略启用完整校验覆盖
- Java 签名覆盖扩展：`getPackageArchiveInfo` 支持本包路径重定向并替换签名；`checkSignatures` / `getInstallSourceInfo` 同时覆盖 `PackageManager` 接口与 `ApplicationPackageManager` 实现，`getInstallSourceInfo` 仅改写查询本包的结果；`MessageDigest` 支持 SHA-256/SHA-1/MD5 的精确官方证书 DER 摘要替换（含 `digest(byte[], int, int)`）；`SignatureSnapshot` 支持多摘要算法；hook 初始化捕获 `Throwable` 并安全回退旧实现
- 新增 `bypass_sign_enhance_mode`（`auto`/`on`/`off`）：默认按引擎自动选择增强等级；高风险 `getPackageInfo` hook 仅用于 strong / GOTBinder 或显式 `on`，并限制为公开 2 参重载、只处理本包请求；外包签名读取加入缓存，避免 Android 17 启动卡死回归
- 原生防检测：mix 与 seccomp 档支持 `openat2` 路径重定向（保留 `open_how` 标志）；mix 补 `pread64`/`readv`/`preadv`/`preadv2` 的 `/proc/self/{status,maps,smaps}` 清洗并隐藏 FPA 临时库/缓存映射，非法 `readv iovcnt` 直接返回错误避免回退读取原始 maps；openat 路径改写失败改为返回 EFAULT，避免继续放行补丁包路径；远程路径改为按页分段读取直到 NUL，避免跨页读取失败；FPA 原生监控线程改用普通 binder 命名
- 修复与适配：Android 17 `libbinder.so` 改用 `dl_iterate_phdr` 定位 GOT，相对动态指针回退改用真实加载基址；强档 seccomp 安装失败时记录降级诊断并继续 Java + binder 覆盖；`IProcessObserver.onProcessStarted` / `IUidObserver` 重载适配（b49df28）；mix openat 重定向增加 `mix_redirect_fd` 诊断事件

### 启动页与转场体验

- 启动页显示状态改为可保存状态：旋转、分屏、切换语言、清理数据等 Activity 重建不再重播启动页
- 外观设置增加进程级缓存，二级页首帧不再重复读 SharedPreferences；清数据时同步失效缓存
- 二级页跳转改为不透明页面的跟手推入/让位退出，预测性返回和返回滑动移除透明度渐隐；转场首帧后延迟启用顶栏/浮层玻璃模糊
- 模块仓库：筛选排序结果缓存并改用稳定列表 key，详情页延迟初始化 WebView、复用 Markwon；签名管理异步加载签名列表；多用户管理切页签不再残留旧列表、缓存应用图标并避免启动期重复 binder 探测

### 全量代码审计修复

- 签名编辑内层的预测性返回补齐移除透明度渐隐，与页面/浮层/主标签的跟手转场保持一致
- 主界面导入 APK、补丁页预置签名 APK、签名页导入 JKS 的文件读取改到后台线程，避免大文件阻塞主线程；日志分享写文件同样移出主线程
- 仓库解析过滤空包名并按包名去重，避免列表重复 key 崩溃与详情页空包名异常；模块详情 WebView 退出时销毁释放
- 修复安装 staging 重名文件冲突时的死循环、split 安装 session 重名条目与并发安装临时 base 文件互相覆盖；多用户切换页签时不再残留上一页签的错误提示
- 修复补丁配置页重新生成配置时丢失 `bypass_sign_enhance_mode`、模块选择图标误用外层包名的问题；补充文件名去重与仓库清洗单测


## [5.8.1] - 2027-01-02

Android 17 预测性返回 × 应用内返回手势全面适配，并按 12 条 Android 17 优化建议升级过签、Native、打包与测试链路；同时彻底移除 5.8.0 的修补智能体检与修补预设。

### 预测性返回（系统 + 应用内）

- 系统跨 Activity：`FpaPage` 默认不再注册 `BackHandler`，交还 Android 15+/17 的预测性返回转场框架，由 `overrideActivityTransition` 驱动跟手侧滑/渐隐；仅退出确认、Patch 中等需要拦截的页面声明 `interceptBack` 并播放应用内跟手动画（含取消回弹）
- 应用内：主界面非首页标签支持返回手势跟手侧滑/缩放并回到「应用」页，首页标签交给系统退出动画；`FpaSheet` 与签名编辑浮层在关闭动画或不可关闭阶段吞掉返回避免穿透宿主 Activity；签名编辑内层不再抢占外层手势；所有返回回调与弹窗路径复核三语

### 移除 5.8.0 实验功能

- 彻底移除「修补智能体检」与「修补预设」：删除 `PatchAdvisor`、`PatchPreset`、`PatchInsights` 及对应 JVM 单测，清理修补配置页入口/浮层、工具页提示、备份格式中的 `presets` 字段（旧备份中的 presets 会被忽略）、三语 `patch_advisor_*`/`patch_preset_*` 字符串与相关文档宣传

### 内置模块选择

- 内置模块选择页底部确认键改为悬浮液态玻璃胶囊，显示「确定 · 已选 N 个」，滚动列表底部预留胶囊空间，三语同步

### 过签与 Native（12 条 Android 17 优化建议）

1. 过签引擎抽象：新增 `SignBypassEngine` 插件接口、`BypassEngineRegistry` 工厂与独立引擎实现；`JNI_OnLoad` 生成能力自检字符串（seccomp/dobby/plt/binder/user_notif/api），`SignBypass.enable()` 按能力记录错误码并降级（`ERR_SECCOMP_UNAVAILABLE`、`ERR_DOBBY_UNAVAILABLE`、`ERR_USER_NOTIF_UNAVAILABLE`、`ERR_BINDER_UNAVAILABLE` 等）
2. GOTBinder 防御性编程：改写 GOT 槽位前校验对齐、可读映射与页权限，写入后回读影子校验并验证页权限恢复，失败回滚原值；PLT 槽位同样增加对齐/映射校验与写后回读
3. ArtMethod 入口替换影子校验：LSPlant / LSPlantNoInline 在写入入口回读比对，不一致立即恢复 backup 并报错
4. 签名链路不可变快照：新增 `SignatureSnapshot`（v1），启动时一次性捕获当前/历史签名与 SHA-256，`PackageInfo`、`SigningInfo`、`InstallSourceInfo`、`MessageDigest`、`hasSigningCertificate` 与 NPatch archive 路径统一从快照读取
5. SVC 直接系统调用观测：seccomp 通知路径识别指令指针不在 libc 映射内的 `openat` 访问并记录 `raw_svc_observed`；XPatch PLT 档安装非阻塞 `SECCOMP_RET_USER_NOTIF` 观察器（全部 CONTINUE，不硬拦）并提示切换 seccomp/GOTBinder
6. 引擎档位语义别名与组合校验：`config.json` 增加 `bypass_sign_alias`（seccomp_only/hook_only/mix/got_plt/binder_safe 等），核心与打包侧统一语义表；打包阶段非法 engine+type 组合直接报错
7. Android 17 大屏适配：Manifest 复核无 `screenOrientation`/`resizeableActivity`/`min|maxAspectRatio` opt-out；`FpaPage`/`FpaSheet` 内容限制最大宽度 840dp 居中；修补时检测目标 targetSdk≥37 与 Manifest opt-out 并输出大屏异常提示 + 配置页提示卡
8. MessageQueue 无锁兼容性探测：新增 `MessageQueueCompat`，启动时只读探测 Android 17 MessageQueue 私有字段/方法可访问性并记录 `message_queue_probe`，失败标注降级建议
9. 类加载路径加固：`FPAClassLoader` 增加 loadClass 重入保护、debug 下记录类来源（boot/dex/dex-parent/super）与 loader、dex buffer duplicate 强引用生命周期管理及诊断事件
10. 过签可诊断性：新增 `DiagnosticEvents`（FPADiag JSON 行 + FPA 日志文件 `_framework/FPADIAG`）与 native `fpa_diag_log`，覆盖过签自检/引擎/redirect/signature_replace/signing_info/install_source/checkSignatures/PLT/GOT/raw_svc；未捕获异常处理器附带最近事件关联崩溃
11. 打包完整性校验：新增 `tools/verify_apk_integrity.py` 接入 CI，校验 `resources.arsc` STORED+4 字节对齐、所有 .so 的 ELF64 PT_LOAD 16KB 对齐与 STORED 偏移、渠道块 `0x71777777/0x71777775`；`libpine.so` 重排为 16KB 兼容 ELF 布局；修补完成校验渠道块保留
12. 上游基线与测试矩阵：新增 `UPSTREAM_DIFF.md` 记录上游基线/分支差异；README 补充支持范围与已知不兼容类型；新增 `tools/smoke/`（4 类代表样例构建脚本、矩阵 JSON 与 adb 自动化冒烟执行器）；新增过签别名与组合校验 JVM 单测

## [5.8.0] - 2027-01-01

功能创新版本：修补智能体检、修补预设、备份与迁移中心、模块作用域一键推荐与修补配置状态恢复，并补充 JVM 单元测试。

### 修补智能体检与预设

- 修补配置页顶部新增只读体检卡片：读取 APK 体积、Split 数、FPA 补丁标记与设备存储、Shizuku、所有文件访问权限、导出目录状态，按危险/警告/提示分级展示原因，并支持一键应用 LSPlant + FPA seccomp 稳定推荐配置（不覆盖签名与高级选项）
- 新增修补预设管理：保存 / 重命名 / 克隆 / 删除 / 套用 / 设为默认与最近使用恢复；预设保存 Hook 核心、过签引擎与档位、签名选择、高级开关、独立模式与内置模块，缺失的内置模块套用时自动跳过并提示
- 预设使用 JSON 文件原子写入、损坏回退为空状态，并接入备份中心导入导出

### 备份与迁移中心

- 工具页新增「备份与迁移」：导出 / 导入 `.fpa-backup.json`，包含修补预设、模块作用域、外观设置、通用偏好与导出目录设置
- 备份带格式版本、SHA-256 校验和；导入前预览新增 / 覆盖预设数与作用域应用数，可选择合并或覆盖导入，导入前自动快照当前配置，任一步失败尽量整体回滚
- 备份默认只导出白名单配置，不包含任何签名 jks 私钥、密钥库或别名密码；作用域导入校验包名防止路径穿越，逐目标复用原子写入

### 体验与质量

- 模块作用域页新增「一键启用推荐模块」按钮与启用结果提示；修补配置页关键字段使用 `rememberSaveable`，在旋转与进程重建后尽量恢复，并自动记录最近使用的修补配置
- 为体检规则、预设名称与配置归一化补充 JVM 单元测试，CI 构建前运行 `testReleaseUnitTest`
- 三语（简体中文 / English / 中文（喵喵））同步新增 5.8.0 文案；不修改 native 过签核心

## [5.7.9] - 2027-01-01

修复版本：全面审查并修复修补/安装/文件 IO/模块作用域/仓库缓存/界面状态与原生过签中的稳定性问题，补充多语言安装提示。

### 修补、安装与文件 IO

- 修补流程：`startPatch` 失败与取消时正确复位运行状态并清理临时源 APK；修补开始按钮防重复点击；进度浮层关闭时只清理本次缓存，不再误删导出产物或签名临时文件
- 修补写入 APK：修复 stub 与内嵌 dex 槽位冲突（会覆盖或跳槽已有 `classesN.dex` 的问题）；确保压缩包与流在异常时正确关闭；`.apks` 预解包与内置模块恢复前清理残留目录
- 导出与下载：`LastPatchExport` 保存改为备份-替换-恢复流程，读取损坏时自动回退备份；复制循环修复 0 字节提前结束；`HttpUtils` 校验 HTTP 状态码与完整性，下载改为 `.part` 临时文件 + 原子改名并保证失败回调不丢失
- APK 安装：`PMUtils` 改用应用上下文、补全安装会话清理与错误提示、修复并发 staging 目录/重名 split 覆盖；`InstallProvider` 处理空 Intent 与系统所有失败状态，安装结果/拉起失败文案支持三语；收窄 `InstallProvider` 导出并给文件选择代理补透明主题
- 文件写入统一原子写（同目录临时文件 + fsync + rename），签名配置读取/删除容错、清理未引用 jks，模块作用域文件原子写入；`SystemFileSelector` 修复回调表泄漏与空数据/权限异常崩溃

### 模块、作用域与仓库

- 模块仓库：预取线程池回调与重置竞态、失败后立即允许重试、磁盘缓存唯一临时文件；详情页版本加载错误可重试并正确复位加载态；缓存回退时仍显示错误与刷新入口
- 模块服务：解析 `module.prop` 改用 UTF-8 并关闭输入流；API 版本枚举限制上限避免恶意超大版本卡死；远程偏好更新/删除加锁并原子写；作用域申请参数去空白
- 清理数据时同步清理 `/Android/media/<包名>` 下 FPA 作用域文件并重置仓库内存缓存，避免残留模块作用域继续生效
- 守护服务：命令执行改为并发读输出，超时真正生效；`pm uninstall` 检查失败并抛出异常；`pm` 成功判定兼容无输出子命令

### 界面、核心与原生

- `FpaPage`/`FpaSheet`/`FpaMessageDialog`：返回键与预测性返回可禁用、加载遮罩改为引用计数、弹窗取消不再误触发确认动作；签名编辑内层不再抢占外层预测性返回动画
- 工具页导出项改为 `ON_RESUME` 刷新且不再持有 Activity；用户管理切换 Tab 时正确传播协程取消；`Async.runAsyncThread2` 使用其命名的单线程池并修复主线程 Handler 竞态
- 核心加载器：修复 ABI 库搜索路径双斜杠与多 ABI 回退、资源加载判空、类加载器 boot loader 判空；Hook 分发链未被回调消费时继续后续回调，`invokeOriginalMethod` 回填结果；修复 Hook 表并发与反射私有构造/默认参数
- 原生：过签重定向目标与自身 APK 不可用时跳过并回退 PM Hook；修复 JNI 字符串泄漏、seccomp 重复注册与线程资源泄漏；修复重定向路径字符串并发读写悬空指针

## [5.7.8] - 2027-01-01

修复版本：修补页恢复 5.6 卡片布局（仅内部选项保留液态玻璃滑动选中块）、全面修复预测性返回（Android 17 跨页面跟手渐变淡出）、修复模块仓库加载与交互、优化悬浮液态玻璃胶囊、修复 5.7 遗留问题。

### 修补页回退与修复

- 移除 5.7 在修补页顶部新增的「Hook核心 / 过签方案」悬浮胶囊切换，恢复 5.6 的滚动卡片顺序：Hook核心 → 过签方案 → 签名与打包 → 高级选项 → 补丁形态
- 保留并复用分段选择器内部选项（LSPlant / LSPlant无内联 / Pine，过签引擎 FPA / NPatch / XPatch / GOTBinder 与档位）的液态玻璃选中块点击 / 横向拖动动画
- 分段选择器补充 `systemGestureExclusion()`，避免横向拖动指示块时与系统侧滑返回手势冲突

### 预测性返回与流畅度（Android 17）

- 恢复 Android 14+（含 Android 16/17）通过 `overrideActivityTransition` 注册二级页转场，使 Android 15+ 预测性返回手势按手势进度驱动跨 Activity 的侧滑跟手与渐隐，不再跳过覆盖退化为系统默认动画
- 调整页面进退场动画幅度与时长，侧滑返回时页面跟随手指滑动并渐隐，底层页面平滑回位
- `FpaSheet` 与签名编辑浮层：返回手势进度改在绘制阶段读取，避免每个手势事件触发整页重组；缓存圆角形状；修复关闭后重新出现/重复关闭的闪烁；底部渐隐染色更柔和
- 根容器请求 `FrameRateCategory.High` 高帧率档位（在 144Hz 设备上按系统调度跑满高刷，不强制锁帧）；按压反馈动画改在图层阶段读取，减少每帧重组
- 修复 `SignatureScreen` 名称/密钥库密码跟随开关修改时不同步别名与别名密码、关闭跟随后显示旧值的问题

### 模块仓库修复

- 仓库拉取改用独立 OkHttp 超时，直连新端点 `repoact.dtproj.top` 并保留旧端点兜底；`JsonReader` 流式解析 20MB 响应，安装列表改 HashSet 线性匹配；磁盘缓存由 SharedPreferences 改为 gzip 文件，并清理旧版残留 payload
- 修复并发预取与刷新重复拉取、失败后空白/一直加载：增加拉取防抖与最近错误记录；页面展示缓存内容与刷新进度，加载失败时显示错误说明与「刷新」重试按钮
- 过滤弹层加载后随仓库更新重算；按应用筛选改为先统计计数、排序后再逐行读取应用图标（单个图标异常不再中断整个列表）
- 筛选条件显示应用名称而非包名；清除筛选按钮扩大到 32dp；修正胶囊高度未测量时列表顶部留白不足导致的跳动；搜索/描述字段统一空值安全处理，列表 key 防重复崩溃
- 优化适用应用列表：一次读取已安装应用映射替代逐个查询，修复重复/空 key 风险

### 悬浮胶囊液态玻璃与细节

- 仅优化模块仓库 / 用户管理 / 修补页通用悬浮胶囊 `FpaFloatingGlassBar`：默认改用 Kyant Backdrop 的 `Capsule` 形态，叠加折射 `lens`、高光 `Highlight`、投影 `Shadow` 与内阴影 `InnerShadow`，保留手写细描边提升通透层次；普通顶部返回栏保持不变
- 工具页导出项随笔迹/主页状态刷新，从修补页返回后立即显示刚修补完的产物；默认导出目录直接使用 `getExternalFilesDir`，不再手动拼接外部存储路径
- 修复现代模块同时含 legacy `xposedminversion` 时覆盖 `module.prop` API 版本号的问题
- 补充模块仓库加载失败多语言文案（简体中文 / English / 中文（喵喵））

## [5.7] - 2027-01-01

功能版本：模块作用域推荐模块、模块仓库 / 修补页 / 用户管理固定悬浮液态玻璃胶囊与可拖动滑动分段选择、启动页 850ms、XPatch 风格导出目录、iOS 级全局动效与 Android 17 预测性返回、自定义配色、签名管理优化。

### 模块推荐（参考 XPatch）

- `AppHelper` 解析模块声明的推荐作用域：legacy 读取 AndroidManifest `xposedscope` 字符串数组，modern 读取 APK 内 `META-INF/xposed/scope.list`；模块描述优先读取 `module.prop` 的 `description`，其次 `xposeddescription` / 应用描述
- 模块作用域页与修补页内置模块选择共用 `ModuleListCard` 卡片：显示图标、名称、包名/版本、模块描述与「推荐」标记，推荐模块置顶排序
- 模块作用域页新增「全部 / 已启用 / 推荐」筛选；修补页保留搜索与多选开关，点卡片可跳转模块设置页/主页

### 悬浮液态玻璃胶囊与滑动选择

- 新增可复用的 `FpaFloatingGlassBar` 固定悬浮液态玻璃胶囊（Backdrop 实时模糊 + 高光描边），模块仓库、修补配置、用户管理页面内容从胶囊下方滚过并实时模糊
- 模块仓库：胶囊固定承载「默认排序 / 更新时间」与作用域筛选，搜索框留在列表内随内容滚动
- 修补配置：胶囊固定承载「Hook核心 / 过签方案」切换，外层切换仅淡入切换、胶囊高度平滑变化，下方滚动内容顶部留白自动跟随；分组内部选项（Hook核心 / 过签引擎 / 档位）的液态玻璃选中块支持点击或拖动左右滑动
- 用户管理：胶囊固定承载「模块 / App」切换
- `SegmentedControl` 升级为液态玻璃选中块，支持点击与横向拖动滑动，松手吸附到最近选项，切换带弹性缓动过渡

### 启动页与导出

- Compose 启动页调整为总时长约 850ms（淡出前停留 610ms，淡出 240ms），期间最多等待首屏数据到开始淡出前
- 工具页导出参考 XPatch：新增可持久化的 **导出目录**（系统目录选择器 SAF tree，支持重选与恢复默认目录），导出时直接写入所选目录，未设置或权限失效时回退应用专属输出目录（`Android/data/<包名>/files/输出`）
- 工具页与修补完成页统一导出最近一次成功修补的产物（单 APK 或 split `.apks`），重名自动追加序号，导出后提示完整保存路径；清理缓存保留产物与导出目录，清理数据一并清除

### 全局动效与预测性返回（适配 Android 17）

- 统一 iOS 风格缓动曲线 `FpaEaseOut` / `FpaEaseStandard`；Tab 切换加入淡入淡出 + 轻位移 + 缩放，加载遮罩、FpaSheet 入场退场、按压反馈与列表动画统一弹簧/缓出手感
- Android 16+（含 Android 17）不再用 `overrideActivityTransition` 覆盖页面转场，交由系统原生预测性返回动画处理；Android 14/15 与低版本保持原有转场兜底
- `FpaSheet` 与签名编辑页接入 Compose `PredictiveBackHandler`：返回手势跟手位移、缩放、淡出与圆角裁切，松手弹簧回弹或提交关闭，底层页面以动画配色轻微染色提示层级
- 外观页新增 **自定义强调色**（HEX 输入 + RGB 滑杆 + 实时预览），与 6 个预设色并列；新增 **动画配色**，默认跟随强调色并可单独覆盖，用于预测性返回染色等转场元素

### 签名管理优化

- 修复签名表单翻译：三套语言统一为 名称 / 密钥库密码 / 别名 / 别名密码，并同步修正错误提示与列表摘要中的英文残留
- 密钥库密码与别名密码支持显示/隐藏切换；输入密钥库密码后面板自动 **读取别名列表** 并可直接点选，同时保留「读取别名」按钮手动刷新，错误提示更明确
- 新增「别名与名称一致」「别名密码与密钥库密码一致」两个开关，导入和编辑均可按需启用；编辑自定义签名保存后自动刷新列表

### 问题修复

- 修正签名列表与表单中的翻译残留，完善导出目录权限失效、SAF 写入失败回退与清理数据的边界处理，确保导出产物在缓存清理前持久化

## [5.6] - 2027-01-01

功能版本：恢复并缩短 Compose 启动页、主页长按新增卸载、工具页导出最近修补产物、全局动效升级，以及过签兜底与修补提速。

### 启动页

- **只保留 Compose 启动页**：恢复 5.4 的液态玻璃品牌启动页（`fpa/ui/SplashScreen.kt` 与 `FpaSplashHost`），主题系统 Splash 改为同色背景 + 透明图标，冷启动只看到 Compose 启动页；停留与淡出总时长缩短到约 700ms（最低 460ms，等待首屏数据最多至 700ms，淡出 240ms）

### 主页长按与卸载

- 主页长按已修补应用菜单底部新增 **卸载应用**：先弹出确认框，确认后优先通过 Shizuku 静默卸载；无权限或卸载失败时自动回退系统卸载确认框；卸载成功或从系统卸载界面返回后自动刷新应用列表
- `PMUtils.uninstallApk` 改为返回是否成功拉起卸载界面并记录异常，新增 `MainActions.uninstallApp`

### 工具页导出

- 工具页新增「导出」分区与 **导出最近修补的应用** 条目：每次修补成功后把产物留存到私有 `filesDir/last_patch`（单 APK 或 split 打包成 `.apks`），显示应用名与时间，点击打开系统保存框自选目录导出
- 清理缓存不会删除该导出源，下一次成功修补覆盖，清理数据随 filesDir 一并清除；`LastPatchExport.save` 在 Patch 成功回调内、缓存被清理前完成持久化

### 全局动效（适配 Android 17）

- **Tab 切换过渡**：`MainScreen` 内容区改用 `AnimatedContent`，根据左右切换方向做淡入淡出 + 轻微水平位移
- **二级页面转场**：所有 FPA 页面统一轻推 + 淡入转场；Android 14+ 在 `FpaActivity` 通过 `overrideActivityTransition` 设置并保留 `enableOnBackInvokedCallback` 以兼容 Android 17 预测性返回，低版本由主题 `FpaWindowAnimation` 兜底
- **弹窗与浮层动效**：全局加载遮罩加入淡入 + 缩放动效；`FpaSheet` 增加淡入 + 上浮入场与延迟关闭退场动画，关闭被拒绝时自动恢复显示
- **列表与按压反馈**：应用列表项目加入 `animateItem()` 增删/位移动画；主页应用卡片与工具页条目统一加入 `fpaPressFeedback` 弹性按压缩放（只观察事件不拦截点击，尊重系统动画缩放）

### 过签增强与修补提速

- **同步上游最新状态**：NPatch 最新 SeccompV 同步（`624973e3`）已核对仍为最新；XPatch 最新修复中，dobby 重定向返回 false 时不再当作成功，dobby 档失败自动用 PLT 重定向兜底，mix 档改为同时尝试 dobby + PLT（新增 `enable_io_redirect_xp_mix`）
- FPA 引擎 Level 2 的 dobby 失败时自动回退 seccomp 重定向；NPatch basic/high/extreme 的 dobby 失败时自动回退 SeccompV
- **修补提速**：`AppPatchHandler` 缓存源 APK 的 `PackageInfo`，一次解析同时用于包名、版本号与签名读取；split 签名密钥库只加载一次并最多 4 路并行签名，保持产物顺序与失败汇总

### 问题修复

- `PMUtils.getApkSign` / `getInstallSign` 增加 `signingInfo` 与签名数组为空时的防护；`getApkSignHash` 改用 `getPackageArchiveInfo` 修复传入路径永远取不到签名的问题

## [5.5.2] - 2027-01-01

修复版本：重构 Shizuku 连接与 DexOpt、补齐主页长按操作、增强签名管理与工具页存储清理。

### Shizuku 与 DexOpt

- **重构 Shizuku UserService 连接管理**：`DaemonServiceController` 统一负责持久绑定、主线程状态回调、`pingBinder` 存活校验、`linkToDeath` 监听、断线自动重连（最多 5 次指数退避）与超时重试；修复 `refreshXposedServices()` 抛异常时状态永远停在「Shizuku 已授权 · 正在连接」的问题，并通过 `MainActivity` 监听器实时刷新连接状态与用户管理可用状态
- **修复 DexOpt 的 DeadObjectException**：`doDexOpt` 改为返回执行结果字符串，远程调用统一走 `callWithReconnect`（binder 死亡/DeadObjectException 时清理缓存、自动重连并重试一次），失败改为 Toast 提示具体原因而不抛出原始异常
- **DexOpt 改为真正加速**：daemon 内优先执行 `cmd package compile -m speed -f <pkg>`，失败时回退到 `IPackageManager.performDexOptMode(pkg, true, "speed", ...)`；不再使用原来的 `verify` 过滤
- 安装、卸载与仓库下载安装等远程调用同样接入死 binder 重试，降低 Shizuku 重连后的偶发失败

### 主页长按应用菜单

- 长按已修补应用的菜单按顺序补齐为：**启动**（立刻启动应用）/ **立即停止**（通过 Shizuku `am force-stop` 立即终止进程）/ **重新启动**（停止后重新拉起应用并 Toast 结果）/ DexOpt 优化 / 查看运行日志 / 重新 Patch
- 新增 `IRemoteService.forceStopPackage(String)`（事务号 27）与 `MainActions.launchApp` / `forceStopApp` / `restartApp`；无启动入口或无 Shizuku 权限时给出明确提示

### 签名管理

- **保存前校验密钥库**：校验名称、密钥库密码、别名与别名密码非空，并实际加载密钥库（JKS / PKCS12 / BKS）确认别名存在且为私钥条目、别名密码正确，失败时弹出具体原因而不是等到打包阶段才报错；`AppPatchHandler` 复用同一加载逻辑
- **修复签名选择错位**：`PatchConfigScreen` 改为按签名 ID（`useSignConfigId`）保存当前选择并自动迁移旧版索引，新增/删除签名后不再选错；`ConfigUtils` 新增字符串读写
- **签名列表界面优化**：每项新增内置/自定义图标与「内置签名 · 别名 / 自定义签名 · 别名」摘要，去掉名称重复显示
- **修复提示弹窗「确定」无响应**：补齐 `SignatureScreen` 与 `PatchConfigScreen` 提示弹窗的 `onConfirm`，并让 `FpaMessageDialog` 在未传 `onConfirm` 时默认执行 `onDismiss`

### 工具页存储清理

- 工具页「系统与服务」下方新增「存储」分区：**清理缓存**（清除 cacheDir / externalCacheDir 并提示释放大小）与 **清理数据**（二次确认后清除 SharedPreferences、自定义签名、仓库缓存、补丁配置与临时文件，保留 `fp.dex` 并重新释放内置签名，随后重新加载界面），图标与 zh / en / zh-rMO 三套文案齐全
- 版本号 5.5.2（versionCode 59）

本分支的变更记录，版本号沿用 `AppManager/build.gradle` 中的 `versionName`。

## [5.5] - 2027-01-01

功能版本：移除 5.4 的 Compose 启动页、主页支持下拉刷新、修复独立模式失效、模块作用域与内置模块支持搜索/跳转、新增语言切换（含「中文（喵喵）」）。

### 界面与交互

- **移除 5.4 的 Compose 启动层**：删除 `fpa/ui/SplashScreen.kt` 与 `FpaSplashHost`，冷启动直接进入主界面；保留主题中的 `windowSplashScreenBackground` / `windowSplashScreenAnimatedIcon` 系统 Splash 配置与 `fpa_splash_background` 颜色
- **主页下拉刷新**：`AppsScreen` 使用 Miuix `PullToRefresh`，支持在应用列表、空态与搜索态下拉刷新；新增 `MainUiState.refreshing` 区分用户主动刷新与首次加载，刷新文案走多语言
- **模块作用域搜索**：`ModuleScopeScreen` 顶部新增搜索框，可按模块名称或包名实时过滤，无匹配时显示空态提示
- **独立模式「选择内置模块」交互对齐模块作用域**：`EmbedModulesSheet` 每项改为独立卡片，点击卡片跳转模块设置页/主页（与模块作用域一致），右侧 `Switch` 负责勾选；列表顶部支持按模块名/包名/版本搜索

### 独立模式修复

- **根因**：5.2 Compose 重写 `PatchConfigScreen` 时，局部状态 `standalone`、`useDynamicLoader` 与 `PatchConfig` 同名字段冲突，在 `PatchConfig().apply { standalone = standalone }` 中被局部变量遮蔽，导致 `pc.standalone` 恒为 `false`——补丁产物既不写 `fpa/modules.json` / 内置模块，运行时也仍走管理器模式，表现为「独立模式失效」
- 重命名局部状态为 `standaloneMode` / `dynamicLoaderEnabled` 并正确写入 `PatchConfig`，独立模式与动态加载开关恢复生效
- **重新 Patch 恢复内置模块**：`Patcher_PrePatch` 读取上次补丁包的 `fpa/modules.json` 并把模块解到缓存，`AppPatchConfigActivity` 通过 Intent 带回 `embeddedModules`，重新 Patch 不再丢失已选内置模块

### 语言

- 工具页新增「语言」入口（`ic_language` 图标 + 当前语言摘要），列出 4 项：跟随系统 / English / 中文（简体）/ 中文（喵喵）
- 移植 NPatch 的语言切换方式：新增 `fun.fpa.utils.AppLanguage`，语言 tag 存入 `CONFIG` 偏好；`FPAApp` 与新增的 `fpa.ui.FpaActivity`（全部 9 个 Activity 统一继承）在 `attachBaseContext` 时用带 Locale 的 `ConfigurationContext` 包装，选择后 `recreate()` 立即生效
- 新增 `values-zh-rMO/strings.xml`（「中文（喵喵）」），覆盖全部 358 条文案，占位符与默认中文逐条对齐
- 新增 `tools_language_title`、`language_system`、`language_picker_title`、`module_scope_search_hint`、`refresh_pull_down` / `refresh_release` / `refresh_refreshing` / `refresh_refreshed` 等字符串（zh / en / zh-rMO 三套齐全），同步移除已废弃的 `splash_*` 字符串

### 版本

- 版本号 5.5（versionCode 58）

## [5.4] - 2027-01-01

功能版本：关于页作者与社区图标专属化、新增液态玻璃品牌启动页、过签引擎同步 NPatch / XPatch 上游更新。

### 关于页

- **作者合并**：`crushAV`（Android 17 分支维护 · github.com/crushAV）并入 `𝓕𝓵𝓾𝓽𝓽𝓮𝓻` 条目，作者区收敛为两位：上游作者 `wxichen`、作者兼维护者 `𝓕𝓵𝓾𝓽𝓽𝓮𝓻`（QQ 180132763）
- **作者专属头像**：`wxichen` 使用新绘制的靛蓝渐变「W」徽标（`ic_author_wxichen`），`𝓕𝓵𝓾𝓽𝓽𝓮𝓻` 使用水墨头像（`ic_author_flutter`）
- **联系方式入口**：作者行右侧提供 GitHub / QQ 两个胶囊按钮，分别跳转 GitHub 主页或 QQ 资料卡，不再整行只有一个跳转
- **社区图标各用各的**：Telegram 频道使用 FUN 开箱图标（`ic_group_telegram`），QQ 群使用「为」字徽标（`ic_group_qq`）；删除不再使用的 `ic_person`
- 过签引擎说明文案同步最新能力：NPatch 的 seccomp 档为纯 Seccomp-BPF 重定向，XPatch 的 dobby 档覆盖 openat2 + stat 伪装 + maps 过滤

### 液态玻璃启动页

- 新增 `fpa/ui/SplashScreen.kt`：`FpaSplashHost` 覆盖在首屏之上，双色柔光背景 + 半透明玻璃卡片承载应用图标，弹簧缩放入场，下方显示 `FPA` 标题、`Android 17 · Miuix · Liquid Glass` 副标、进度条、加载提示与版本号
- 首屏应用列表加载完成后 360ms 淡出（最少展示约 0.65s，最多等待 3.6s）；展示期间拦截点击，避免误触底下还不可见的首页；深浅色主题跟随设置
- 主题补充 `windowSplashScreenBackground`（新增 `fpa_splash_background`，含 `values-night` 深色值）与 `windowSplashScreenAnimatedIcon`，冷启动的系统 Splash 与 Compose 启动层同色系衔接

### 过签引擎同步上游

- **NPatch · SeccompV（4 档 seccomp）**：移植 `7723mod/NPatch` dev 分支 `624973e3` 的 `seccompv.cpp` 为 `seccomp_redirect_np.cpp`。纯 Seccomp-BPF + `SIGSYS` 信号处理器，不 inline hook 任何 libc 导出：拦截 `openat` / `openat2` / `readlinkat` / `newfstatat` / `statx` / `faccessat` / `faccessat2` / `statfs`，把指向补丁包的访问重定向到原始 APK，并伪造 `readlinkat` 结果；带 RW→RX 匿名 `ori_syscall_page` 指令页（BPF 白名单 IP）、`rt_sigaction(SIGSYS)` / `prctl(PR_SET_NO_NEW_PRIVS)` 影子、`/data/data` ↔ `/data/user/0` 双路径匹配与 ` (deleted)` 后缀容忍；豁免 `libfpacore` / `libfpa` / `liblsplant` / `libpine` / `libdobby` 自身的调用。成功后额外叠加 `enable_io_redirect_np` 的 open/stat/maps/dl_iterate_phdr 过滤，补齐 seccompV 不处理的 maps 与模块枚举隐藏；安装失败时自动回退旧的 `enable_io_redirect_np`
- **XPatch · dobby 档升级为完整 io_redirect**：`np_io_redirect.cpp` 新增 `openat2` hook、`/proc/self/maps` / `smaps` 过滤（memfd 输出，剔除 libfpacore / libpine / liblsplant 等注入条目），与原有的 openat / open / fopen / stat / lstat / fstatat / statx 大小伪装、`dl_iterate_phdr` 过滤组成完整实现；`enable_io_redirect_dobby` 改为返回 `boolean`，FPA 2 档与 XPatch 2 档都取到真实安装结果并写日志
- **XPatch · 签名校验层**：移植上游 `CheckSignaturesBypass` 到 `PMSignBypass.hookCheckSignatures()`，hook `ApplicationPackageManager.checkSignatures(String, String)` 与 `(int, int)`，本包参与比较时返回 `SIGNATURE_MATCH`
- XPatch 3 档 mix（FPA 自有 seccomp 用户态通知 + binder 重定向）与 4 档 plt（GOT/PLT 槽改写）保持不变
- 版本号 5.4（versionCode 57）

## [5.3.1] - 2027-01-01

细节打磨版本：补齐 5.3 留下的旧问题，不改界面结构。

### 强调色一致性

- 修复未开启动态配色时仍写死 Miuix 默认主色的问题：`AppsScreen` 的「清除」按钮与图标、`ToolsScreen` 的功能图标、`AboutScreen` 的链接文字统一改用 `LocalAccentColor`，跟随「外观 → 强调色」变化
- `PatchConfigScreen` 的三处错误提示（版本号校验错误、失败阶段标题、失败状态 ✕）由主题主色改为语义化的 `colors.error`

### 文案国际化

- 抽取约 230 处散落在 Compose 代码里的硬编码中文到 `strings.xml`，并补齐 `values-en` 英文翻译（此前英文包里缺失的 `patch_signature_missing_*` 四条也已补上），切换系统语言即可完整显示英文界面
- `UiSettings` 的枚举（主题模式、强调色、玻璃强度、界面密度）不再保存中文文案，改为保存文案资源 id，`label` / `summary` 通过 `@Composable` getter 读取

### 结构整理

- 拆分 1200 余行的 `PatchConfigScreen.kt`：`PatchConfigModels.kt`（阶段 / 模块数据与引擎档位等纯函数）、`PatchConfigActions.kt`（安装 / 卸载 / 导出等非 UI 操作）、`PatchConfigComponents.kt`（分组卡片、`ValueRow`、`StageCard`）、`PatchConfigSections.kt`（Hook 核心 / 过签方案 / 签名与打包 / 高级选项 / 补丁形态，以及签名、内置模块、进度三个浮层），主文件只保留状态与流程编排
- 7 处「`Thread {}` + `Handler(Looper.getMainLooper()).post`」全部改为协程：页面加载改用 `LaunchedEffect` + `withContext(Dispatchers.IO)`，Patch 执行改用 `rememberCoroutineScope` 并在主调度器上更新进度与阶段状态（`AppPicker`、`ModuleScope`、`PatchConfig`、`RepoDetail`、`RepoList`）
- 四个宿主 Activity 归位到 `fpa.ui.pages`：`LogViewerActivity`、`RepoAct`、`RepoItemAct`、`AppPatchConfigActivity`；`AndroidManifest`、`MainActivity` 与 `Patcher_PrePatch` 的引用同步更新

### 二级页玻璃顶栏

- `PageTopBar` 接入 Backdrop：内容层铺在 `layerBackdrop` 里，顶栏用 `drawBackdrop` 做 `vibrancy` + `blur` 并叠一层跟随深浅色的半透明表面，模糊与表面不透明度跟随「玻璃强度」设置，与首页悬浮液态玻璃底栏同一套效果
- 新增 `LocalGlassStyle`（模糊半径 / 折射半径 / 表面不透明度 / 深浅色），由 `FpaPageTheme` 注入；`FpaPage` 与全屏浮层 `FpaSheet` 共用同一顶栏高度 `PageTopBarHeight`

### 资源与依赖清理

- 删除无引用的资源：3 个 `string-array`、2 个 `plurals`，以及 `styles.xml` 中不再使用的 `Widget.FPA.FloatingActionButton`、`ThemeOverlay.FPA.MaterialAlertDialog`（主题里的 `floatingActionButtonStyle` / `materialAlertDialogTheme` 一并移除）
- 移除 `AppManager` 不再使用的 `viewBinding`、`appcompat` 与 `RadioGridLayout` 依赖

### 仓库与 CI

- 升级 GitHub Actions：`actions/checkout@v7`、`actions/setup-java@v6`、`actions/cache@v6`、`actions/upload-artifact@v7`，消除 Node.js 20 弃用告警
- 清理历史构建产物：删除 Release 之外残留的 Actions artifacts 与本地旧版 APK
- 版本号 5.3.1（versionCode 56）

## [5.3] - 2027-01-01

### 界面架构

- 外观设置从 `ThemeSettings`（模式 + 动态取色）扩展为完整的 `UiSettings` 模型：主题模式、强调色、玻璃强度、界面密度、底栏标签、触感反馈，新增键与 5.2 的存储键兼容，老用户升级不丢设置
- 新增 `LocalAccentColor` 与 `LocalUiSpacing` 两个 CompositionLocal：强调色与间距不再写死在各页面，底栏高亮、选中对勾、页内图标统一跟随强调色；应用 / 工具 / 外观 / 关于四页的边距与列表间距改由「界面密度」统一驱动
- 新增 `fpa/ui/components/CommonUi.kt` 组件层：`SectionHeader`、`SettingsCard`、`ChoiceRow`、`SwitchRow`、`SegmentedControl`、`ColorSwatch`、`AppearancePreview`，设置类页面不再各自拼装控件
- `LiquidBottomBar` 支持传入模糊半径、折射半径与形状，玻璃强度从渲染层可调；关闭标签文字时底栏自动降为纯图标布局
- 切换标签页按设置给出触感反馈

### 外观功能

- 强调色：FPA 蓝 / 堇紫 / 青碧 / 森绿 / 琥珀 / 玫红六档，动态配色开启时同时作为 Monet 种子色
- 液态玻璃：轻 / 标准 / 强三档，对应不同的模糊半径、折射强度与表面不透明度
- 界面密度：紧凑 / 标准 / 舒适，控制横向留白与列表间距
- 底栏标签文字开关、触感反馈开关
- 外观页顶部实时预览卡：模拟当前主题下的列表与悬浮玻璃底栏，并显示标签开关效果
- 「恢复默认外观」一键复位

### 关于页

- 新增「作者」分区：上游 wxichen（[FPA-Android17](https://github.com/wxichen/FPA-Android17)）、Android 17 分支维护 crushAV、作者 𝓕𝓵𝓾𝓽𝓽𝓮𝓻（QQ 180132763），圆形渐变首字母头像 + 角色说明，条目可点击跳转主页 / QQ
- 介绍区重做：渐变胶囊特性标签（免 Root · Android 17 · Liquid Glass）+ 一段说明插桩原理的正文，替代原来单行简介
- 修复 𝓕𝓵𝓾𝓽𝓽𝓮𝓻 的 QQ 点击跳到了 QQ 群：新增 `MainActions.openQq` / `MainActivity.openQqNumber`，优先 `mqqapi://card/show_pslcard` 资料卡深链、其次 `mqqwpa://im/chat`，最后才回退网页，不再写死群号 766234575

### 全局 UI 架构（二级页 Compose 化）

- 「重构 UI 架构应用到全局」：所有剩余的原 XML / AppCompat 二级页与对话框全部重写为 Compose + Miuix，统一读取外观设置（强调色 / 间距 / 深浅色 / 玻璃）
    - `RepoAct` → `RepoListScreen`：搜索、默认 / 更新时间排序、按适用应用筛选、模块卡片与适用应用列表
    - `RepoItemAct` → `RepoDetailScreen`：模块信息（WebView）与模块下载两页签、按 tag 分组的版本卡片（Markwon 渲染更新说明）、文件下载安装 / 浏览器下载
    - `AppPatchConfigActivity` → `PatchConfigScreen`：Hook 核心、过签引擎与档位、签名与打包、高级选项、补丁形态、进度浮层（阶段列表 + 安装 / 复制到 Download）
    - `UserManagementActivity` → `UserManageScreen`：模块 / App 两页签、多用户安装状态与补装
    - `LogViewerActivity` + `LogViewerAdapter` → 同包 Compose 重写：来源切换、分页加载、展开 / 收起、复制 / 分享 / 清空
    - `SignatureEditDialog` → `SignatureScreen`（新 `SignatureActivity`）
    - `AppSelectDialog` → `AppPickerScreen`（新 `AppPickerActivity`）
    - `ModuleScopeDialog` → `ModuleScopeScreen`（新 `ModuleScopeActivity`）
- 新增 `fpa/ui/pages/PageScaffold.kt` 二级页骨架：`FpaPageTheme`（读取 `ThemePreferences` 并注入 Miuix 主题 / `LocalAccentColor` / `LocalUiSpacing`）、`FpaPage`、`PageTopBar`、`FpaSheet`、`FpaMessageDialog`、`FpaActionListDialog`、`FpaLoading` 全局加载遮罩、`drawableToImageBitmap`
- `Async.runLoading` 不再弹系统 `ProgressDialog`，改由 `FpaLoading` 的 Compose 全局遮罩展示（主界面与所有二级页共用）
- 删除旧页面 Java 与四个旧 Dialog（`SignatureEditDialog` / `AppSelectDialog` / `AppPatchDialog` / `ModuleScopeDialog`）及 `LogViewerAdapter`；`AndroidManifest` 同步注册新 Activity

### 构建

- 版本号 5.3（versionCode 55）

## [5.2.1] - 2027-01-01

### 修复

- 修复 Compose 启动即崩溃：`ExceptionInInitializerError` / `NoSuchFieldException: No field _value`。R8 full mode 重命名了 `kotlin.SafePublicationLazyImpl._value`，但该类通过 `AtomicReferenceFieldUpdater.newUpdater(..., "_value")` 按名称反射字段；已在 `proguard-rules.pro` 中保留 `kotlin.SafePublicationLazyImpl`
- 版本号 5.2.1（versionCode 54）

## [5.2] - 2027-01-01

以 5.1 为基线的主界面重构：引入 Miuix Compose 设计语言，并用 AndroidLiquidGlass 的 Backdrop 实现悬浮液态玻璃底栏。5.1 的全部运行时、过签、打包器修复完整保留。

### 界面

- 主界面由 XML/RecyclerView 重写为 Jetpack Compose 单 Activity，使用 Miuix 0.9.4 组件与主题体系
- 四栏底部导航：应用 / 工具 / 外观 / 关于；底栏为 AndroidLiquidGlass（Backdrop 2.0.2）实时模糊 + 折射的悬浮胶囊，滚动列表与卡片会从玻璃下方穿过并被模糊
- 应用列表支持搜索、下拉/刷新、卡片标签（内核与补丁版本），点击进入模块作用域，长按执行 DexOpt / 查看日志 / 重新 Patch
- 「工具」页整合模块仓库、签名管理、多用户管理、所有文件权限与 Shizuku 服务状态
- 「外观」页支持跟随系统 / 浅色 / 深色与 Monet 动态配色，设置持久化到 SharedPreferences
- 「关于」页包含版本与构建信息、官方社区入口，以及 Miuix / Backdrop (Android Liquid Glass) / Shapes 的开源许可「公告」弹窗
- 适配 Android 17 边到边显示：状态栏 / 刘海 / 手势条使用 WindowInsets 安全区，界面图标按深浅色自动切换系统栏图标颜色

### 构建

- 引入 Kotlin 2.4.21 与 Compose Compiler 插件（`android.builtInKotlin=false`、`android.newDsl=false`），以便消费 Miuix / Backdrop 的 Kotlin 2.4 元数据
- AppManager 的 compileSdk 提升至 Android 37.2（Compose 1.13 需要 37.1+，Backdrop 2.0.2 需要 37.2+），targetSdk 保持 37
- 新增依赖：`top.yukonga.miuix.kmp:miuix-ui:0.9.4`、`io.github.kyant0:backdrop:2.0.2`、`io.github.kyant0:shapes:1.2.1`、`androidx.activity:activity-compose:1.13.0`
- 版本号 5.2（versionCode 53）

## [5.1] - 2027-01-01

以 v5.0-android17 为基线做的一轮全面缺陷修复，覆盖核心运行时、各过签引擎、打包器与 UI。完整分析与影响面见 `docs/BUGFIX_5.1.md`。

### 核心运行时 / 模块加载

- `NpSignBypass.hookJavaIo` 在 `proceed()` 之后才改写构造参数，ZipFile / FileInputStream 的路径重定向实际从未生效；改为先改参数再执行
- 多进程并发解包改为「各自写临时文件 + 原子改名」：修复 `fpa/source.apk`、内置模块 APK、`core.so` 在多进程应用启动时被并发截断导致的校验失败/崩溃
- 解包与拷贝流失败不再被静默吞掉（`copyStream` 改为抛错），并校验解包后大小
- `ModuleClassLoader` / `FPAClassLoader.getResourceAsStream` 读完资源即关闭 ZipFile/JarFile，修复 fd 泄漏
- `EmbeddedModuleProvider` 的 CRC 缓存改为并发安全，`preload` 加锁并兜底异常
- `FPAInit` 配置解析改用 `optString`，单个可选字段缺失不再中断后续配置读取；补全 ZipFile/流关闭与空条目检查
- `FPAInit` 移除每次启动都创建、1 秒后即退出的无效保活线程

### 签名绕过层

- `PMSignBypass`：`packageInfo.packageName` 为空时的 NPE；`hooksInstalled` 改原子布尔避免重复安装
- `PMSignBypass.hasSigningCertificate` 同时 hook `(String, byte[], int)` 与 `(int uid, byte[], int)` 两个重载
- 摘要 hook 的算法名归一化（兼容 `SHA256` / `SHA-256`）
- `checkAndFillTargetAppSign` 补齐 ZipFile 关闭、applicationInfo/sign 空值保护
- `AppEntry.resolveDelegate` 在目标没有自定义工厂时标记已解析，避免每次实例化都加锁重试
- `HookBridge` 的 hookMap 改为 `ConcurrentHashMap`，避免多线程首次调用竞态
- Native：seccomp 通知线程在 `NOTIF_RECV` 失败分支泄漏请求/响应缓冲的问题（两处）；`np_io_redirect` 安装失败仍误报成功、stat 计数数据竞争；PLT 轮询线程无锁读 `g_patched` 以及 `g_slots` 只增不读

### 打包器 / AppManager

- 修复 `writeTargetApkNoNested` 开启文件提供器时漏写 `fpa/fp` 条目、fp dex 槽位多跳一位（classesN 不连续导致 dex 不被加载）的问题
- 统一 hook core/包装 dex 的资源流关闭，缺失资源时明确报错
- `get_signature` 兼容 Android 14+：优先读 `SigningInfo`，为空再回退 `signatures`，失败直接报错而不是 NPE
- `Patcher_PrePatch`：`.apks` 解包跳过目录与 `toc.pb` 等非 APK 条目、防路径穿越、补 mkdirs 与 ZipFile/流关闭
- 重新 Patch 时独立模式开关通过 Intent 正确带回配置页
- 版本号输入校验限制在 1..2100000000，避免写入 manifest 后安装解析失败
- `MainActivity` 后台扫描线程未捕获异常会直接崩溃进程并卡死加载框，已加兜底并保证 UI 清理
- `AppPatchDialog` 安装前签名比较的空值保护；导出 APK/APKS 用 try-with-resources 并在失败时清理半截文件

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
