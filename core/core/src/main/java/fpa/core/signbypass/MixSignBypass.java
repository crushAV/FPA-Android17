package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * Mix：使用独立的 PM + seccomp 流程实现签名绕过。
 */
class MixSignBypass extends BaseNativeSignBypass {
    @Override
    public void enable() throws Exception {
        PMSignBypass.enableSignBypassByHook();

        String target = getRedirectTarget();
        if (!hasUsableRedirect(target)) {
            FPAHook.log0("FPA", "mix native redirect skipped: no usable redirect target");
            return;
        }
        NativeCalls.enable_io_redirect_mix(AppEnv.selfApk, target);
        FPAHook.log0("FPA", "mix native redirect enabled from " + AppEnv.selfApk + " to " + target);
    }
}
