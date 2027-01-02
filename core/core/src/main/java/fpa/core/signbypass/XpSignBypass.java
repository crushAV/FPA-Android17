package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.core.diagnostics.DiagnosticEvents;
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
    public boolean enable() throws Exception {
        String target = getRedirectTarget();
        // Java 侧对齐 XPatch 最新实现：
        // PMSignBypass 负责 Parcel/getPackageInfo/checkSignatures/hasSigningCertificate/
        // 安装来源/摘要等签名外观；AppInfoCompatHooks 补齐上游 AppInfoHooks 的工厂还原，
        // 以及文件/APK 路径外观，避免应用直接读补丁包路径时看到 fpa.AppEntry。
        PMSignBypass.enableSignBypassByHook();
        if (type >= AppEnv.BYPASS_SIGN_MIX
                || AppEnv.resolveSignBypassEnhanceLevel() >= AppEnv.SIGN_BYPASS_ENHANCE_STANDARD) {
            PMSignBypass.ensureStandardEnhanceHooks();
        }
        PMSignBypass.ensureGetPackageInfoHook();
        AppInfoCompatHooks.installFactoryHooks();
        AppInfoCompatHooks.installApplicationInfoHooks();
        AppInfoCompatHooks.installApkPathHooks();
        AppInfoCompatHooks.installFileAccessorHooks();
        // 与 XPatch 源码一致：没有原包或 selfApk 时 native 重定向无意义，直接跳过。
        if (AppEnv.selfApk == null || target == null || target.isEmpty()
                || !new java.io.File(target).isFile()) {
            FPAHook.log0("FPA", "xp native redirect skipped: no usable origin apk, java layer only");
            DiagnosticEvents.record("bypass", "xp_engine_start", "degraded",
                    "type=" + type + " reason=origin_apk_missing");
            return true;
        }
        DiagnosticEvents.record("bypass", "xp_engine_start", "running",
                "type=" + type + " source=" + AppEnv.selfApk + " target=" + target);
        switch (type) {
            case AppEnv.BYPASS_SIGN_SECCOMP -> {
                boolean ok = NativeCalls.enable_io_redirect(AppEnv.selfApk, target);
                DiagnosticEvents.record("bypass", "native_redirect", ok ? "ok" : "failed",
                        "engine=xpatch type=1 method=seccomp");
                FPAHook.log0("FPA", "xp seccomp redirect ok=" + ok + " " + AppEnv.selfApk + " -> " + target);
                return ok;
            }
            case AppEnv.BYPASS_SIGN_HOOK -> {
                boolean ok = NativeCalls.enable_io_redirect_dobby(AppEnv.selfApk, target);
                DiagnosticEvents.record("bypass", "native_redirect", ok ? "ok" : "failed",
                        "engine=xpatch type=2 method=dobby");
                if (!ok) {
                    // 同步上游最新：dobby 返回 false 时明确失败，并用 PLT 重定向兜底。
                    boolean fallback = NativeCalls.enable_io_redirect_plt(AppEnv.selfApk, target);
                    FPAHook.log0("FPA", "xp dobby redirect failed, fallback plt ok=" + fallback
                            + " " + AppEnv.selfApk + " -> " + target);
                    return fallback;
                } else {
                    FPAHook.log0("FPA", "xp dobby redirect ok=true " + AppEnv.selfApk + " -> " + target);
                    return true;
                }
            }
            case AppEnv.BYPASS_SIGN_MIX -> {
                // 同步上游最新：mix 同时尝试 dobby 与 PLT，任一成功即生效。
                boolean ok = NativeCalls.enable_io_redirect_xp_mix(AppEnv.selfApk, target);
                DiagnosticEvents.record("bypass", "native_redirect", ok ? "ok" : "failed",
                        "engine=xpatch type=3 method=dobby_plt");
                FPAHook.log0("FPA", "xp mix redirect (dobby+plt) ok=" + ok + " "
                        + AppEnv.selfApk + " -> " + target);
                return ok;
            }
            case AppEnv.BYPASS_SIGN_PLT -> {
                boolean ok = NativeCalls.enable_io_redirect_plt(AppEnv.selfApk, target);
                DiagnosticEvents.record("bypass", "native_redirect", ok ? "ok" : "failed",
                        "engine=xpatch type=4 method=plt");
                if (ok) {
                    try {
                        boolean observer = NativeCalls.install_svc_observer(AppEnv.selfApk, target);
                        DiagnosticEvents.record("bypass", "svc_observer_install",
                                observer ? "ok" : "degraded", "engine=xpatch type=4");
                    } catch (Throwable t) {
                        DiagnosticEvents.record("bypass", "svc_observer_install", "degraded",
                                "error=" + t.getClass().getSimpleName());
                    }
                }
                FPAHook.log0("FPA", "xp plt redirect ok=" + ok + " " + AppEnv.selfApk + " -> " + target);
                return ok;
            }
            default -> {
                FPAHook.log0("FPA", "xp bypass unsupported type " + type);
                return false;
            }
        }
    }
}
