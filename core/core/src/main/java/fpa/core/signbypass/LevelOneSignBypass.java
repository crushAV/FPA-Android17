package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.core.diagnostics.DiagnosticEvents;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * 等级 1：使用普通 native IO 重定向实现签名绕过。
 */
class LevelOneSignBypass extends BaseNativeSignBypass {
    @Override
    public boolean enable() throws Exception {
        PMSignBypass.enableSignBypassByHook();
        String target = getRedirectTarget();
        if (!hasUsableRedirect(target)) {
            FPAHook.log0("FPA", "io redirect skipped: no usable redirect target");
            return true;
        }
        boolean ok = NativeCalls.enable_io_redirect(AppEnv.selfApk, target);
        DiagnosticEvents.record("bypass", "native_redirect", ok ? "ok" : "failed",
                "engine=fpa type=1 method=seccomp source=" + AppEnv.selfApk + " target=" + target);
        FPAHook.log0("FPA", "io redirect enabled=" + ok + " from " + AppEnv.selfApk + " to " + target);
        return ok;
    }
}
