package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.core.diagnostics.DiagnosticEvents;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * 等级 2：使用 dobby native IO 重定向实现签名绕过。
 */
class LevelTwoSignBypass extends BaseNativeSignBypass {
    @Override
    public boolean enable() throws Exception {
        PMSignBypass.enableSignBypassByHook();
        String target = getRedirectTarget();
        if (!hasUsableRedirect(target)) {
            FPAHook.log0("FPA", "io redirect(dobby) skipped: no usable redirect target");
            return true;
        }
        boolean ok = NativeCalls.enable_io_redirect_dobby(AppEnv.selfApk, target);
        DiagnosticEvents.record("bypass", "native_redirect", ok ? "ok" : "failed",
                "engine=fpa type=2 method=dobby source=" + AppEnv.selfApk + " target=" + target);
        if (!ok) {
            // 与上游最新一致：dobby 没挂上时不再假装成功，回退 seccomp 重定向。
            boolean fallback = NativeCalls.enable_io_redirect(AppEnv.selfApk, target);
            DiagnosticEvents.record("bypass", "native_redirect_fallback", fallback ? "ok" : "failed",
                    "code=ERR_DOBBY_UNAVAILABLE engine=fpa type=1 method=seccomp");
            FPAHook.log0("FPA", "io redirect(dobby) failed, fallback seccomp ok=" + fallback
                    + " " + AppEnv.selfApk + " -> " + target);
            return fallback;
        } else {
            FPAHook.log0("FPA", "io redirect(dobby) ok=" + ok + " " + AppEnv.selfApk + " -> " + target);
            return true;
        }
    }
}
