package `fun`.fpa.patch

import `fun`.fpa.patcher.PatchConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PatchAdvisorTest {
    private fun healthyInput(
        apkSizeBytes: Long = 100L * 1024 * 1024,
        freeSpaceBytes: Long = 1024L * 1024 * 1024
    ) = AdvisorInput(
        apkSizeBytes = apkSizeBytes,
        freeSpaceBytes = freeSpaceBytes,
        splitCount = 0,
        alreadyPatched = false,
        embeddedModuleCount = 0,
        standalone = false,
        bypassType = PatchConfig.BYPASS_SIGN_SECCOMP,
        dynamicLoader = false,
        signMissing = false,
        shizukuReady = true,
        allFilesGranted = true,
        exportDirLost = false
    )

    @Test
    fun healthyInputHasNoIssues() {
        val report = PatchAdvisor.analyze(healthyInput())
        assertFalse(report.hasIssues)
        assertEquals(0, report.dangerCount)
        assertEquals(PatchConfig.HOOK_CORE_LSPLANT, report.recommendedHookCore)
        assertEquals(PatchConfig.BYPASS_ENGINE_FPA, report.recommendedEngine)
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, report.recommendedBypassType)
    }

    @Test
    fun lowStorageIsReportedAsDangerWithMegabyteArguments() {
        val report = PatchAdvisor.analyze(
            healthyInput(
                apkSizeBytes = 100L * 1024 * 1024,
                freeSpaceBytes = 100L * 1024 * 1024
            )
        )
        val item = report.items.first()
        assertEquals(AdvisorIssue.LOW_STORAGE, item.issue)
        assertEquals(AdvisorSeverity.DANGER, item.issue.severity)
        // 100 MB * 2 + 64 MB 安全余量
        assertEquals(264L, item.arg1)
        assertEquals(100L, item.arg2)
        assertEquals(1, report.dangerCount)
    }

    @Test
    fun estimateRequiredBytesHonorsOriginApkRequirement() {
        val size = 64L * 1024 * 1024
        val margin = 64L * 1024 * 1024
        assertEquals(size + margin, PatchAdvisor.estimateRequiredBytes(size, PatchConfig.BYPASS_SIGN_DISABLE, false))
        assertEquals(
            size * 2 + margin,
            PatchAdvisor.estimateRequiredBytes(size, PatchConfig.BYPASS_SIGN_SECCOMP, false)
        )
        assertEquals(
            size * 2 + margin,
            PatchAdvisor.estimateRequiredBytes(size, PatchConfig.BYPASS_SIGN_DISABLE, true)
        )
        assertEquals(0L, PatchAdvisor.estimateRequiredBytes(0L, PatchConfig.BYPASS_SIGN_SECCOMP, true))
    }

    @Test
    fun configurationWarningsAreReported() {
        val report = PatchAdvisor.analyze(
            healthyInput().copy(
                alreadyPatched = true,
                embeddedModuleCount = 10,
                standalone = false,
                bypassType = PatchConfig.BYPASS_SIGN_DISABLE,
                signMissing = true,
                shizukuReady = false,
                allFilesGranted = false,
                exportDirLost = true
            )
        )
        val issues = report.items.map { it.issue }.toSet()
        assertTrue(issues.contains(AdvisorIssue.ALREADY_PATCHED))
        assertTrue(issues.contains(AdvisorIssue.SIGNATURE_MISSING))
        assertTrue(issues.contains(AdvisorIssue.EMBEDDED_WITHOUT_STANDALONE))
        assertTrue(issues.contains(AdvisorIssue.BYPASS_DISABLED))
        assertTrue(issues.contains(AdvisorIssue.LARGE_MODULES))
        assertTrue(issues.contains(AdvisorIssue.NO_SHIZUKU))
        assertTrue(issues.contains(AdvisorIssue.NO_ALL_FILES))
        assertTrue(issues.contains(AdvisorIssue.EXPORT_DIR_LOST))
        // 按严重程度从高到低展示，便于用户先处理阻塞问题
        val ordering = report.items.map { it.issue.severity.ordinal }
        assertEquals(ordering.sortedDescending(), ordering)
    }

    @Test
    fun embeddedModulesWithStandaloneAreNotWarned() {
        val report = PatchAdvisor.analyze(
            healthyInput().copy(embeddedModuleCount = 2, standalone = true)
        )
        assertFalse(report.items.any { it.issue == AdvisorIssue.EMBEDDED_WITHOUT_STANDALONE })
    }
}
