package `fun`.fpa.patcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PatchConfigAliasTest {

    @Test
    fun resolveAliasPerEngine() {
        assertEquals(PatchConfig.BYPASS_SIGN_DISABLE, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, "off"))
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, "seccomp_only"))
        assertEquals(PatchConfig.BYPASS_SIGN_HOOK, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, "hook_only"))
        assertEquals(PatchConfig.BYPASS_SIGN_MIX, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, "mix"))
        assertEquals(PatchConfig.BYPASS_SIGN_STRONG, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, "strong"))
        assertEquals(PatchConfig.BYPASS_SIGN_STRONG, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, "android17"))
        assertEquals(-1, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, "strong"))

        assertEquals(PatchConfig.BYPASS_SIGN_DISABLE, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, "off"))
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, "basic"))
        assertEquals(PatchConfig.BYPASS_SIGN_HOOK, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, "high"))
        assertEquals(PatchConfig.BYPASS_SIGN_MIX, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, "extreme"))
        assertEquals(PatchConfig.BYPASS_SIGN_PLT, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, "seccomp_v"))

        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_XPATCH, "seccomp_only"))
        assertEquals(PatchConfig.BYPASS_SIGN_HOOK, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_XPATCH, "hook_only"))
        assertEquals(PatchConfig.BYPASS_SIGN_MIX, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_XPATCH, "mix"))
        assertEquals(PatchConfig.BYPASS_SIGN_PLT, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_XPATCH, "got_plt"))
        assertEquals(PatchConfig.BYPASS_SIGN_DISABLE, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_XPATCH, "off"))

        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_GOTBINDER, "binder_safe"))
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_GOTBINDER, "mix"))
        assertEquals(-1, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_GOTBINDER, "got_plt"))
        assertEquals(-1, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, "unknown"))
        assertEquals(-1, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, null))
    }

    @Test
    fun aliasRoundTripStable() {
        assertEquals("off", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.BYPASS_SIGN_DISABLE))
        assertEquals("seccomp_only", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.BYPASS_SIGN_SECCOMP))
        assertEquals("hook_only", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.BYPASS_SIGN_HOOK))
        assertEquals("mix", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.BYPASS_SIGN_MIX))
        assertEquals("strong", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.BYPASS_SIGN_STRONG))
        assertEquals("basic", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, PatchConfig.BYPASS_SIGN_SECCOMP))
        assertEquals("seccomp_v", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, PatchConfig.BYPASS_SIGN_PLT))
        assertEquals("got_plt", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_XPATCH, PatchConfig.BYPASS_SIGN_PLT))
        assertEquals("off", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_XPATCH, PatchConfig.BYPASS_SIGN_DISABLE))
        assertEquals("binder_safe", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_GOTBINDER, PatchConfig.BYPASS_SIGN_SECCOMP))
        assertEquals("invalid", PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.BYPASS_SIGN_PLT))

        for (type in PatchConfig.BYPASS_SIGN_DISABLE..PatchConfig.BYPASS_SIGN_PLT) {
            if (!PatchConfig.isBypassTypeSupported(PatchConfig.BYPASS_ENGINE_NPATCH, type)) continue
            val alias = PatchConfig.describeBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, type)
            assertEquals(type, PatchConfig.resolveBypassAlias(PatchConfig.BYPASS_ENGINE_NPATCH, alias))
        }
    }

    @Test
    fun validateCombinationRejectsIllegalValues() {
        for (engine in PatchConfig.BYPASS_ENGINE_FPA..PatchConfig.BYPASS_ENGINE_GOTBINDER) {
            for (type in 0..PatchConfig.BYPASS_SIGN_STRONG) {
                if (PatchConfig.isBypassTypeSupported(engine, type)) {
                    PatchConfig.validateBypassCombination(engine, type)
                } else {
                    assertFalse(PatchConfig.isBypassTypeSupported(engine, type))
                    assertTrue(runCatching { PatchConfig.validateBypassCombination(engine, type) }.isFailure)
                }
            }
        }
        assertTrue(runCatching { PatchConfig.validateBypassCombination(99, PatchConfig.BYPASS_SIGN_SECCOMP) }.isFailure)
    }

    @Test
    fun normalizationCoercesCrossEngineAndInvalidValues() {
        assertEquals(PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.normalizeBypassEngine(99))
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, PatchConfig.normalizeBypassSignType(PatchConfig.BYPASS_SIGN_PLT))
        assertEquals(PatchConfig.BYPASS_SIGN_STRONG, PatchConfig.normalizeBypassSignType(PatchConfig.BYPASS_SIGN_STRONG))
        assertEquals(PatchConfig.BYPASS_SIGN_DISABLE, PatchConfig.coerceBypassType(PatchConfig.BYPASS_ENGINE_XPATCH, PatchConfig.BYPASS_SIGN_DISABLE))
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, PatchConfig.coerceBypassType(PatchConfig.BYPASS_ENGINE_GOTBINDER, PatchConfig.BYPASS_SIGN_MIX))
        assertEquals(PatchConfig.BYPASS_SIGN_HOOK, PatchConfig.coerceBypassType(PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.BYPASS_SIGN_HOOK))
        assertEquals("fpa", PatchConfig.describeBypassEngine(99))
        assertEquals(PatchConfig.BYPASS_SIGN_STRONG, PatchConfig.coerceBypassType(
            PatchConfig.BYPASS_ENGINE_FPA, PatchConfig.BYPASS_SIGN_STRONG))
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, PatchConfig.coerceBypassType(
            PatchConfig.BYPASS_ENGINE_NPATCH, PatchConfig.BYPASS_SIGN_STRONG))
    }

    @Test
    fun enhanceModeNormalizesToAutoOnOff() {
        assertEquals("auto", PatchConfig.normalizeBypassEnhanceMode(null))
        assertEquals("auto", PatchConfig.normalizeBypassEnhanceMode("unknown"))
        assertEquals("on", PatchConfig.normalizeBypassEnhanceMode(" ON "))
        assertEquals("off", PatchConfig.normalizeBypassEnhanceMode("off"))
    }
}
