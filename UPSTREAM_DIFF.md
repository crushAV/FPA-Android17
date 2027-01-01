# 上游基线与本分支差异（UPSTREAM_DIFF）

## 上游基线

| 上游 | 基线 commit | 日期 | 说明 |
| --- | --- | --- | --- |
| [wxichen / FPA-Android17](https://github.com/wxichen/FPA-Android17) | `1a1594a59ff5840f2247e2e1acb21f913f21bfd2` | 2026-12-06 | `docs: README 补充 GOTBinder 引擎说明`（截至 2027-01-02 的 main 最新） |
| [fun-fpa / FPAPublic](https://github.com/fun-fpa/FPAPublic) | 无公开可查 commit | - | 上游文档标注的基础项目；2027-01-02 通过 GitHub API 查询返回 404（非公开/已迁移），仅记录为上游来源 |

同步策略：上游有更新时以 commit hash + 日期记录在本文档，按文件审阅后手动摘取；每次同步必须重跑
`./gradlew :AppManager:testDebugUnitTest` 与 `tools/verify_apk_integrity.py`，避免覆盖本分支的 Android 17
适配、打包修正与签名链路改动。不直接整树 merge。

## 本分支相对上游的主要分歧

| 领域 | 本分支改动 | 主要文件 |
| --- | --- | --- |
| Android 17 runtime | `sdk_int >= 37` 跳过 ART 内部 hook，仅保留 ArtMethod 入口替换 + 影子校验；符号/能力缺失记录错误码并降级 | `core/core/src/main/java/fpa/core/`, `hook/lsplant`, `hook/lsplantnoline` |
| 类加载 | `BaseDexClassLoader` 内存构造器不可用，`FPAClassLoader` 组合 `InMemoryDexClassLoader`，带重入保护/来源追踪/buffer 生命周期 | `core/core/src/main/java/fpa/core/FPAClassLoader.java` |
| 过签引擎 | 四引擎（FPA / NPatch / XPatch / GOTBinder）+ 插件注册表 + 能力自检 + 语义别名 | `core/core/src/main/java/fpa/core/signbypass/` |
| 过签诊断 | `DiagnosticEvents` / `FPADiag` / native `fpa_diag_log` 结构化事件 + 崩溃关联 | `core/core/src/main/java/fpa/core/diagnostics/`, `first-pass` |
| GOTBinder/PLT | GOT 槽位映射/对齐校验、写后回读影子校验、页权限恢复校验；raw SVC 观测器 | `core/core/src/main/cpp/got_binder.cpp`, `xp_plt_redirect.cpp`, `svc_detector.cpp` |
| 签名链路 | `SignatureSnapshot` 不可变快照统一输出；补齐 history/install source | `core/core/src/main/java/fpa/core/signbypass/PMSignBypass.java`, `SignatureSnapshot.java` |
| 打包链路 | `resources.arsc` STORED 对齐、渠道块保留与校验、16KB ELF/zipalign 校验脚本、libpine 重排 | `AppManager/.../AppPatchHandler.java`, `tools/verify_apk_integrity.py` |
| Android 17 大屏/MessageQueue | 大屏最大宽度与 opt-out 提示、`MessageQueueCompat` 探测 | `fpa/ui/pages/PageScaffold.kt`, `MessageQueueCompat.java` |
| UI | Compose + Miuix 全面重构、液态玻璃导航/胶囊、预测性返回系统 + 应用内适配；移除上游实验引擎/保留已有过签、本分支 5.8.0 智能体检/预设 | `AppManager/src/main/java/fpa/ui/` |
| 测试与发布 | JVM 单测、别名/组合校验测试、4 类冒烟矩阵脚本、CI 完整性与 Release 自动化 | `AppManager/src/test/`, `tools/smoke/`, `.github/workflows/build.yml` |
