package fpa.ui.pages

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.setValue
import `fun`.fpa.R
import `fun`.fpa.helper.AppHelper
import `fun`.fpa.patcher.PatchConfig
import `fun`.fpa.patcher.SignConfig

/** 描述单个 Patch 阶段的实时状态。 */
internal class PatchStage(val id: Int, val title: String, initialStatus: Int) {
    var status by mutableStateOf(initialStatus)
}

/** 可内置到补丁应用里的已安装模块条目。 */
internal data class ModuleChoice(
    val info: AppHelper.ModuleAppInfo,
    val label: String,
    val version: String,
    val recommended: Boolean = false,
    val icon: ImageBitmap? = null
)

internal fun clampSignIndex(index: Int, size: Int): Int {
    if (size <= 0) return 0
    if (index < 0) return 0
    return if (index >= size) size - 1 else index
}

/** 优先按签名 ID 定位，找不到时退回旧版按索引保存的选择。 */
internal fun resolveSignIndex(signConfigs: List<SignConfig>, signId: String, fallbackIndex: Int): Int {
    if (signConfigs.isEmpty()) return 0
    if (signId.isNotEmpty()) {
        val found = signConfigs.indexOfFirst { it.p_custom_id == signId }
        if (found >= 0) return found
    }
    return clampSignIndex(fallbackIndex, signConfigs.size)
}

internal fun hookCoreLabelRes(core: Int): Int = when (core) {
    PatchConfig.HOOK_CORE_PINE -> R.string.patch_hook_core_pine
    PatchConfig.HOOK_CORE_LSPLANT_NOINLINE -> R.string.patch_hook_core_lsplant_noinline
    else -> R.string.patch_hook_core_lsplant
}

internal fun engineNameRes(engine: Int): Int = when (engine) {
    PatchConfig.BYPASS_ENGINE_NPATCH -> R.string.patch_bypass_engine_npatch
    PatchConfig.BYPASS_ENGINE_XPATCH -> R.string.patch_bypass_engine_xpatch
    PatchConfig.BYPASS_ENGINE_GOTBINDER -> R.string.patch_bypass_engine_gotbinder
    else -> R.string.patch_bypass_engine_fpa
}

internal fun engineHintRes(engine: Int): Int = when (engine) {
    PatchConfig.BYPASS_ENGINE_NPATCH -> R.string.patch_bypass_engine_npatch_hint
    PatchConfig.BYPASS_ENGINE_XPATCH -> R.string.patch_bypass_engine_xpatch_hint
    PatchConfig.BYPASS_ENGINE_GOTBINDER -> R.string.patch_bypass_engine_gotbinder_hint
    else -> R.string.patch_bypass_engine_fpa_hint
}

/** 每个过签引擎可选的档位（type -> 文案资源）。 */
internal fun engineLevels(engine: Int): List<Pair<Int, Int>> = when (engine) {
    PatchConfig.BYPASS_ENGINE_NPATCH -> listOf(
        PatchConfig.BYPASS_SIGN_DISABLE to R.string.patch_bypass_none,
        PatchConfig.BYPASS_SIGN_SECCOMP to R.string.patch_bypass_np_basic,
        PatchConfig.BYPASS_SIGN_HOOK to R.string.patch_bypass_np_high,
        PatchConfig.BYPASS_SIGN_MIX to R.string.patch_bypass_np_extreme,
        PatchConfig.BYPASS_SIGN_PLT to R.string.patch_bypass_np_seccomp
    )
    PatchConfig.BYPASS_ENGINE_XPATCH -> listOf(
        PatchConfig.BYPASS_SIGN_DISABLE to R.string.patch_bypass_none,
        PatchConfig.BYPASS_SIGN_SECCOMP to R.string.patch_bypass_seccomp,
        PatchConfig.BYPASS_SIGN_HOOK to R.string.patch_bypass_hook,
        PatchConfig.BYPASS_SIGN_MIX to R.string.patch_bypass_mix,
        PatchConfig.BYPASS_SIGN_PLT to R.string.patch_bypass_plt
    )
    PatchConfig.BYPASS_ENGINE_GOTBINDER -> listOf(
        PatchConfig.BYPASS_SIGN_SECCOMP to R.string.patch_bypass_gb_minimal
    )
    else -> listOf(
        PatchConfig.BYPASS_SIGN_DISABLE to R.string.patch_bypass_none,
        PatchConfig.BYPASS_SIGN_SECCOMP to R.string.patch_bypass_seccomp,
        PatchConfig.BYPASS_SIGN_HOOK to R.string.patch_bypass_hook,
        PatchConfig.BYPASS_SIGN_MIX to R.string.patch_bypass_mix,
        PatchConfig.BYPASS_SIGN_STRONG to R.string.patch_bypass_strong
    )
}

/** 从 Patch 子进程的原始输出里取第一条非空消息作为进度描述。 */
internal fun extractProgressMessage(raw: String): String? {
    if (raw.isEmpty()) return null
    val normalized = raw.replace("\r", "")
    for (line in normalized.split("\n")) {
        val message = line.trim()
        if (message.isNotEmpty()) return message
    }
    return null
}
