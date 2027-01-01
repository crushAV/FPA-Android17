package `fun`.fpa.patch

import `fun`.fpa.patcher.PatchConfig

/** 体检提示的严重程度。 */
enum class AdvisorSeverity {
    INFO,
    WARNING,
    DANGER
}

/** 体检规则标识，UI 层按标识映射三语字符串。 */
enum class AdvisorIssue(val severity: AdvisorSeverity) {
    LOW_STORAGE(AdvisorSeverity.DANGER),
    LARGE_APK(AdvisorSeverity.WARNING),
    ALREADY_PATCHED(AdvisorSeverity.INFO),
    SPLIT_APK(AdvisorSeverity.INFO),
    NO_SHIZUKU(AdvisorSeverity.INFO),
    NO_ALL_FILES(AdvisorSeverity.WARNING),
    SIGNATURE_MISSING(AdvisorSeverity.WARNING),
    EMBEDDED_WITHOUT_STANDALONE(AdvisorSeverity.WARNING),
    BYPASS_DISABLED(AdvisorSeverity.INFO),
    LARGE_MODULES(AdvisorSeverity.INFO),
    EXPORT_DIR_LOST(AdvisorSeverity.WARNING)
}

/**
 * 单条体检提示。arg1/arg2 为格式参数（MB、数量等），由 UI 决定如何展示。
 */
data class AdvisorItem(
    val issue: AdvisorIssue,
    val arg1: Long = 0L,
    val arg2: Long = 0L
)

/**
 * 修补前只读体检的输入快照，全部来自当前配置与设备环境，不触碰 APK 内容。
 */
data class AdvisorInput(
    val apkSizeBytes: Long = 0L,
    val freeSpaceBytes: Long = 0L,
    val splitCount: Int = 0,
    val alreadyPatched: Boolean = false,
    val embeddedModuleCount: Int = 0,
    val standalone: Boolean = false,
    val bypassType: Int = PatchConfig.BYPASS_SIGN_SECCOMP,
    val dynamicLoader: Boolean = false,
    val signMissing: Boolean = false,
    val shizukuReady: Boolean = false,
    val allFilesGranted: Boolean = true,
    val exportDirLost: Boolean = false
)

data class AdvisorReport(
    val items: List<AdvisorItem>,
    val recommendedHookCore: Int = PatchConfig.HOOK_CORE_LSPLANT,
    val recommendedEngine: Int = PatchConfig.BYPASS_ENGINE_FPA,
    val recommendedBypassType: Int = PatchConfig.BYPASS_SIGN_SECCOMP
) {
    val dangerCount: Int get() = items.count { it.issue.severity == AdvisorSeverity.DANGER }
    val warningCount: Int get() = items.count { it.issue.severity == AdvisorSeverity.WARNING }
    val hasIssues: Boolean get() = items.isNotEmpty()
}

/** 修补智能体检：纯规则计算，便于 JVM 单元测试与复用。 */
object PatchAdvisor {
    private const val MB = 1024L * 1024L
    private const val LARGE_APK_BYTES = 300L * MB
    private const val LARGE_MODULE_COUNT = 8
    private const val SAFE_MARGIN_BYTES = 64L * MB

    /**
     * 估算修补输出所需空间：需要内置源 APK 时接近两份体积，
     * 另加安全余量，避免把缓存、签名临时文件算漏。
     */
    fun estimateRequiredBytes(
        apkSizeBytes: Long,
        bypassType: Int,
        dynamicLoader: Boolean
    ): Long {
        if (apkSizeBytes <= 0L) return 0L
        val needsOriginApk = dynamicLoader || bypassType != PatchConfig.BYPASS_SIGN_DISABLE
        val base = if (needsOriginApk) apkSizeBytes * 2L else apkSizeBytes
        return base + SAFE_MARGIN_BYTES
    }

    fun analyze(input: AdvisorInput): AdvisorReport {
        val items = ArrayList<AdvisorItem>()
        val required = estimateRequiredBytes(
            input.apkSizeBytes,
            input.bypassType,
            dynamicLoader = input.dynamicLoader
        )
        if (input.apkSizeBytes > 0L && input.freeSpaceBytes > 0L && input.freeSpaceBytes < required) {
            items.add(
                AdvisorItem(
                    AdvisorIssue.LOW_STORAGE,
                    arg1 = toMbCeil(required),
                    arg2 = toMbFloor(input.freeSpaceBytes)
                )
            )
        }
        if (input.apkSizeBytes >= LARGE_APK_BYTES) {
            items.add(AdvisorItem(AdvisorIssue.LARGE_APK, arg1 = toMbRound(input.apkSizeBytes)))
        }
        if (input.alreadyPatched) {
            items.add(AdvisorItem(AdvisorIssue.ALREADY_PATCHED))
        }
        if (input.splitCount > 0) {
            items.add(AdvisorItem(AdvisorIssue.SPLIT_APK, arg1 = input.splitCount.toLong()))
        }
        if (!input.shizukuReady) {
            items.add(AdvisorItem(AdvisorIssue.NO_SHIZUKU))
        }
        if (!input.allFilesGranted) {
            items.add(AdvisorItem(AdvisorIssue.NO_ALL_FILES))
        }
        if (input.signMissing) {
            items.add(AdvisorItem(AdvisorIssue.SIGNATURE_MISSING))
        }
        if (input.embeddedModuleCount > 0 && !input.standalone) {
            items.add(
                AdvisorItem(
                    AdvisorIssue.EMBEDDED_WITHOUT_STANDALONE,
                    arg1 = input.embeddedModuleCount.toLong()
                )
            )
        }
        if (input.bypassType == PatchConfig.BYPASS_SIGN_DISABLE) {
            items.add(AdvisorItem(AdvisorIssue.BYPASS_DISABLED))
        }
        if (input.embeddedModuleCount > LARGE_MODULE_COUNT) {
            items.add(AdvisorItem(AdvisorIssue.LARGE_MODULES, arg1 = input.embeddedModuleCount.toLong()))
        }
        if (input.exportDirLost) {
            items.add(AdvisorItem(AdvisorIssue.EXPORT_DIR_LOST))
        }
        items.sortByDescending { it.issue.severity.ordinal }
        return AdvisorReport(items = items)
    }

    private fun toMbCeil(bytes: Long): Long = (bytes + MB - 1L) / MB
    private fun toMbFloor(bytes: Long): Long = bytes / MB
    private fun toMbRound(bytes: Long): Long = (bytes + MB / 2L) / MB
}
