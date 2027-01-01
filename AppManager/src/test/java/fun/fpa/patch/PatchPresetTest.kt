package `fun`.fpa.patch

import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.PatchPreset
import `fun`.fpa.patcher.PatchPresetEmbedded
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PatchPresetTest {
    @Test
    fun normalizeNameTrimsCollapsesAndCapsLength() {
        assertEquals("My Preset", PatchPreset.normalizeName("  My   Preset \n "))
        val longName = "a".repeat(80)
        assertEquals(40, PatchPreset.normalizeName(longName).length)
        assertEquals("", PatchPreset.normalizeName("   "))
    }

    @Test
    fun sanitizeNormalizesEngineAndDropsInvalidEmbeddedModules() {
        val preset = PatchPreset.sanitize(
            PatchPreset(
                id = "  id-1 ",
                name = "  Demo  ",
                hookCore = 99,
                bypassEngine = 99,
                bypassType = PatchConfig.BYPASS_SIGN_PLT,
                signIndex = -3,
                embeddedModules = listOf(
                    PatchPresetEmbedded("", "/tmp/a.apk", 2),
                    PatchPresetEmbedded("com.example.mod", "  ", 2),
                    PatchPresetEmbedded("com.example.mod", " /tmp/mod.apk ", 0)
                )
            )
        )
        assertEquals("id-1", preset.id)
        assertEquals("Demo", preset.name)
        assertEquals(PatchConfig.HOOK_CORE_LSPLANT, preset.hookCore)
        assertEquals(PatchConfig.BYPASS_ENGINE_FPA, preset.bypassEngine)
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, preset.bypassType)
        assertEquals(0, preset.signIndex)
        assertEquals(1, preset.embeddedModules.size)
        assertEquals("/tmp/mod.apk", preset.embeddedModules[0].apkPath)
        assertEquals(1, preset.embeddedModules[0].apiLevel)
    }

    @Test
    fun sanitizeKeepsValidXpatchLevel() {
        val preset = PatchPreset.sanitize(
            PatchPreset(
                name = "XPatch",
                bypassEngine = PatchConfig.BYPASS_ENGINE_XPATCH,
                bypassType = PatchConfig.BYPASS_SIGN_PLT
            )
        )
        assertEquals(PatchConfig.BYPASS_ENGINE_XPATCH, preset.bypassEngine)
        assertEquals(PatchConfig.BYPASS_SIGN_PLT, preset.bypassType)
    }

    @Test
    fun sanitizePreservesFlags() {
        val preset = PatchPreset.sanitize(
            PatchPreset(
                name = "Standalone",
                injectFileProvider = true,
                useDynamicLoader = true,
                standalone = true
            )
        )
        assertTrue(preset.injectFileProvider)
        assertTrue(preset.useDynamicLoader)
        assertTrue(preset.standalone)
        assertTrue(preset.embeddedModules.isEmpty())
    }

    @Test
    fun jsonRoundTripPreservesValidatedFields() {
        val preset = PatchPreset(
            id = "preset-1",
            name = "Daily",
            hookCore = PatchConfig.HOOK_CORE_PINE,
            bypassEngine = PatchConfig.BYPASS_ENGINE_NPATCH,
            bypassType = PatchConfig.BYPASS_SIGN_MIX,
            signId = "sign-1",
            signIndex = 2,
            injectFileProvider = true,
            useDynamicLoader = true,
            standalone = true,
            embeddedModules = listOf(PatchPresetEmbedded("com.example.mod", "/tmp/mod.apk", 3))
        )
        val restored = PatchPreset.fromJson(JSONObject(preset.toJson().toString()))
        assertEquals(preset, restored)
    }

    @Test
    fun fromJsonRejectsEmptyNameAndClampsInvalidValues() {
        assertNull(PatchPreset.fromJson(JSONObject().put("name", "   ")))
        val restored = PatchPreset.fromJson(
            JSONObject()
                .put("name", "  Sample  ")
                .put("hookCore", 42)
                .put("bypassEngine", 42)
                .put("bypassType", 99)
                .put("signIndex", -1)
        )
        assertEquals("Sample", restored?.name)
        assertEquals(PatchConfig.HOOK_CORE_LSPLANT, restored?.hookCore)
        assertEquals(PatchConfig.BYPASS_ENGINE_FPA, restored?.bypassEngine)
        assertEquals(PatchConfig.BYPASS_SIGN_SECCOMP, restored?.bypassType)
        assertEquals(0, restored?.signIndex)
    }
}
