# Android 17（API 37）适配说明（5.9.6）

## 预测性返回

- **系统跨 Activity**：`FpaPage` 默认不注册 `BackHandler`，交由 Android 15+/17 框架按手势进度播放
  `overrideActivityTransition` 注册的 `fpa_page_enter/exit/pop_enter/pop_exit` 转场；5.9.0 起转场移除透明度渐隐，
  改为不透明页面完整推入/让位，二级页首帧后延迟启用玻璃模糊；仅当页面需要退出确认
  （`PatchConfigScreen`）或临时不可返回（Patch 进行中）时通过 `interceptBack = true` + `PredictiveBackHandler`
  接管并播放应用内跟手动画，取消时弹簧回弹。
- **应用内**：主界面非首页 Tab 使用 `PredictiveBackHandler` 跟手侧滑/缩放并回到「应用」页；首页 Tab 不拦截，
  由系统播放退出应用动画。`FpaSheet`、签名编辑浮层、Miuix `WindowDialog`（Compose Dialog）均验证返回路径：
  关闭动画期间或不可关闭时吞掉返回，避免穿透宿主 Activity。

## 模块开发者注意：MessageQueue 无锁实现

Android 17 对 `targetSdk 37` 应用启用新的无锁 `MessageQueue`，`mQueue` / `mMessages` / `mBlocked` 等私有字段可能
被移除或不可访问。FPA 自身不 Hook `MessageQueue`；启动时 `MessageQueueCompat.probeAndRecord()` 只读探测并记录
`FPADiag` 事件 `message_queue_probe`（字段/方法总数、可访问数量、`reflectionSafe`、`hint`）。模块请不要依赖
`MessageQueue` 私有字段或私有方法，必须通过反射读写时先判断失败并优雅降级。

## raw SVC 直接系统调用

- seccomp 通知处理器会对访问 `base.apk` 的 `openat` 读取 `seccomp_data.instruction_pointer`；若指令指针不在
  `libc.so` 映射区间内，记录 `raw_svc_observed`（非阻塞，不改变重定向结果）。
- XPatch PLT 档会额外安装一层 `SECCOMP_RET_USER_NOTIF` 观察器，全部返回 `CONTINUE`，仅记录日志并提示切换
  seccomp / GOTBinder 引擎，不硬拦、不与已有硬拦过滤器叠加使用（仅 PLT 档安装）。

## 大屏 / 折叠屏

- FPA Manifest 不声明 `screenOrientation` / `resizeableActivity` / `min|maxAspectRatio` 等 API 37 忽略的 opt-out。
- `FpaPage` / `FpaSheet` 内容区最大宽度 840dp 居中；修补时检测目标 `targetSdk >= 37` 与 Manifest opt-out，
  在修补日志与修补配置页给出「Android 17 大屏可能异常」提示。
