package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * XPatch 引擎的签名绕过。
 *
 * 档位与 XPatch 一致：
 * 1 seccomp —— libc open/openat/fopen 的 inline hook（NPatch 同源的 openat 方案）
 * 2 dobby   —— 完整 io_redirect：openat/open/fopen/openat2 + stat 大小伪装 + maps 过滤
 * 3 mix     —— seccomp 用户态通知 + binder PM 重定向的三层叠加
 * 4 plt     —— GOT/PLT 槽改写，绕过不经 libc 包装层的内联 svc 调用
 *
 * 除 plt 外的三档复用 FPA 已编译进 libfpacore.so 的能力，plt 为新移植的实现。
 */
class XpSignBypass extends BaseNativeSignBypass {

    private final int type;

    private XpSignBypass(int type) {
        this.type = type;
    }

    static SignBypassLevel create(int type) {
        return new XpSignBypass(type);
    }

    @Override
    public void enable() throws Exception {
        String target = getRedirectTarget();
        PMSignBypass.enableSignBypassByHook();
        // 与 XPatch 源码一致：没有原包或 selfApk 时 native 重定向无意义，直接跳过。
        if (AppEnv.selfApk == null || target == null || target.isEmpty()
                || !new java.io.File(target).isFile()) {
            FPAHook.log0("FPA", "xp native redirect skipped: no usable origin apk, java layer only");
            return;
        }
        switch (type) {
            case AppEnv.BYPASS_SIGN_SECCOMP -> {
                NativeCalls.enable_io_redirect(AppEnv.selfApk, target);
                FPAHook.log0("FPA", "xp seccomp redirect " + AppEnv.selfApk + " -> " + target);
            }
            case AppEnv.BYPASS_SIGN_HOOK -> {
                boolean ok = NativeCalls.enable_io_redirect_dobby(AppEnv.selfApk, target);
                FPAHook.log0("FPA", "xp dobby redirect ok=" + ok + " " + AppEnv.selfApk + " -> " + target);
            }
            case AppEnv.BYPASS_SIGN_MIX -> {
                NativeCalls.enable_io_redirect_mix(AppEnv.selfApk, target);
                FPAHook.log0("FPA", "xp mix redirect " + AppEnv.selfApk + " -> " + target);
            }
            case AppEnv.BYPASS_SIGN_PLT -> {
                boolean ok = NativeCalls.enable_io_redirect_plt(AppEnv.selfApk, target);
                FPAHook.log0("FPA", "xp plt redirect ok=" + ok + " " + AppEnv.selfApk + " -> " + target);
            }
            default -> FPAHook.log0("FPA", "xp bypass unsupported type " + type);
        }
    }
}
