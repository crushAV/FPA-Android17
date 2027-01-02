# Android 17（API 37）适配说明（5.9.7）

## 预测性返回

- **系统跨 Activity**：`FpaPage` 默认不注册 `BackHandler`，交由 Android 15+/17 框架按手势进度播放
  `overrideActivityTransition` 注册的 `fpa_page_enter/exit/pop_enter/pop_exit` 转场；5.9.0 起转场移除透明度渐隐，
  改为不透明页面完整推入/让位，二级页首帧后延迟启用玻璃模糊；仅当页面需要退出确认
  （`PatchConfigScreen`）或临时不可返回（Patch 进行中）时通过 `interceptBack = true` 走统一
  `rememberPredictiveBackProgress`（内部仍由 `PredictiveBackHandler` 驱动）接管并播放应用内跟手动画，取消时弹簧回弹。
- **应用内**：5.9.7 起首页非首屏 Tab、`FpaPage` 返回拦截、`FpaSheet` 与签名编辑浮层共用
  `rememberPredictiveBackProgress` 与 `fpaPredictiveBackDim/Transform`：跟手阶段只做不透明位移/缩小与压染
  （进度在绘制阶段读取，避免每个手势事件触发重组），松手提交后播放 `FpaMotion.BACK_COMMIT` 收尾动画，
  取消时统一使用 `FpaMotion.BackCancelSpring`；首页 Tab 不拦截，由系统播放退出应用动画。关闭/动画期间或不可关闭时
  吞掉返回，避免穿透宿主 Activity；Miuix `WindowDialog`（Compose Dialog）保持独立返回路径。
- **筛选浮层整页过渡（6.1.0）**：`FpaSheet(pageSlide = true)` 与二级 Activity 转场保持一致：入场整页右侧滑入、底层内容
  左移 30% 让位；预测性返回整页不透明跟手右滑（不缩放、不压染），底层按进度回位；`closeRequest` 可让选择/清空操作
  复用同一套线性滑出动画，`onCoverProgress` 驱动底层 `graphicsLayer.translationX`（仅绘制阶段读写）。

## 动效与 UI 架构（5.9.7）

- **状态架构**：首页业务状态由 `MainViewModel` 的不可变 `MainUiState` 快照通过 `StateFlow` 暴露，Compose 侧用
  `collectAsStateWithLifecycle` 订阅；扫描已 Patch 应用、作用域同步与图标加载放在 `Dispatchers.IO`，对外只发布新快照。
- **动效 token**：所有 Compose 显式时长动画改用 `FpaMotion` 语义常量 + `fpaTween`（默认 `FpaEaseOut`）；预测性返回
  提交/复位、Tab 切换、浮层、启动页、加载遮罩、分段选择器与按压反馈按语义拆分，避免不同节奏被强行合并。
- **转场同步**：`res/anim/fpa_page_*.xml` 无法引用 Kotlin 常量，时长需与 `FpaMotion.PAGE_OPEN`（320ms）/
  `PAGE_CLOSE`（300ms）手工同步；`pop_enter/pop_exit` 保留线性插值，用于系统预测性返回跟手。
- **图标缓存**：`fpa.ui.util.cachedAppIcon` 使用 `LruCache`（64 项，128px），键必须为“包名#版本号”，应用升级后自动失效。
- **触感**：`FpaHaptics` 仅使用 Compose `HapticFeedback`（`TextHandleMove`）并遵守外观触感开关，不新增 `VIBRATE` 权限。
- **Baseline Profile**：`:baselineprofile` 模块当前提供首页冷启动生成器（Macrobenchmark 1.5.0），可按需扩展
  Tab 切换、仓库列表与修补配置路径；生成任务需连接设备或配置托管设备。

## 6.1.6 动效与日志查看

- **弹簧动效**：`FpaMotion` 新增 `TabSlideSpring` / `TabScaleSpring` / `SheetEnterSpring` / `SheetExitSpring` /
  `PageSlideSpring` / `BackCommitSpring` / `SegmentedSnapSpring` / `SplashRiseSpring`。首页 Tab 位移缩放、返回提交、
  `FpaSheet` 整页与普通浮层开合、加载遮罩退出、签名表单关闭、分段指示块与启动页副标题统一使用可中断弹簧；
  透明度/颜色继续使用 `fpaTween`，系统预测性返回跟手拖动仍是线性插值。
- **日志查看器**：顶部按钮区使用 `FlowRow` 适配长文案；来源加载/翻页/复制/分享/清空均在后台线程执行并用
  generation 丢弃过期回调；复制/分享/清空需「所有文件访问权限」；导出复用固定缓存文件 `fpa-log-export.txt`。
- **加固壳诊断**：壳前阶段通过 `ActivityManager.getHistoricalProcessExitReasons` 记录上次退出原因（reason/status/desc/trace）
  到 `_framework/logs.log`，无 root 也可从日志查看器读取；Strong 档同时恢复 `ApplicationInfo.appComponentFactory`。

## 模块开发者注意：MessageQueue 无锁实现

Android 17 对 `targetSdk 37` 应用启用新的无锁 `MessageQueue`，`mQueue` / `mMessages` / `mBlocked` 等私有字段可能
被移除或不可访问。FPA 自身不 Hook `MessageQueue`；启动时 `MessageQueueCompat.probeAndRecord()` 只读探测并记录
`FPADiag` 事件 `message_queue_probe`（字段/方法总数、可访问数量、`reflectionSafe`、`hint`）。模块请不要依赖
`MessageQueue` 私有字段或私有方法，必须通过反射读写时先判断失败并优雅降级。

## raw SVC 直接系统调用

- seccomp 通知处理器会对访问 `base.apk` 的 `openat` 读取 `seccomp_data.instruction_pointer`；若指令指针不在
  `libc.so` 映射区间内，记录 `raw_svc_observed`（非阻塞，不改变重定向结果）。
- `openat`/`openat2` 命中补丁包自身路径时优先通过 `SECCOMP_IOCTL_NOTIF_ADDFD` 注入指向原 APK 的只读 fd（`openat2` 会从
  目标进程读取 `open_how` 并仅保留 `O_CLOEXEC`/`O_NONBLOCK`/`O_NOCTTY`/`O_PATH`），因此 `dirfd + "base.apk"` 等相对
  路径同样可以重定向；仅 ADDFD 失败时才回退改写绝对路径缓冲区，仍失败则失败关闭返回 `-EACCES`。
- XPatch PLT 档会额外安装一层 `SECCOMP_RET_USER_NOTIF` 观察器，全部返回 `CONTINUE`，仅记录日志并提示切换
  seccomp / GOTBinder 引擎，不硬拦、不与已有硬拦过滤器叠加使用（仅 PLT 档安装）。

## 大屏 / 折叠屏

- FPA Manifest 不声明 `screenOrientation` / `resizeableActivity` / `min|maxAspectRatio` 等 API 37 忽略的 opt-out。
- `FpaPage` / `FpaSheet` 内容区最大宽度 840dp 居中；修补时检测目标 `targetSdk >= 37` 与 Manifest opt-out，
  在修补日志与修补配置页给出「Android 17 大屏可能异常」提示。
