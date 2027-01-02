package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.core.diagnostics.DiagnosticEvents;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * Mix：使用独立的 PM + seccomp 流程实现签名绕过。
 */
class MixSignBypass extends BaseNativeSignBypass {
    @Override
    public boolean enable() throws Exception {
        PMSignBypass.enableSignBypassByHook();

        String target = getRedirectTarget();
        if (!hasUsableRedirect(target)) {
            FPAHook.log0("FPA", "mix native redirect skipped: no usable redirect target");
            return true;
        }
        boolean ok = NativeCalls.enable_io_redirect_mix(AppEnv.selfApk, target);
        DiagnosticEvents.record("bypass", "native_redirect", ok ? "ok" : "failed",
                "engine=fpa type=3 method=mix source=" + AppEnv.selfApk + " target=" + target);
        FPAHook.log0("FPA", "mix native redirect enabled=" + ok + " from " + AppEnv.selfApk + " to " + target);
        return ok;
    }
}
