package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * 等级 1：使用普通 native IO 重定向实现签名绕过。
 */
class LevelOneSignBypass extends BaseNativeSignBypass {
    @Override
    public void enable() throws Exception {
        String target = getRedirectTarget();
        NativeCalls.enable_io_redirect(AppEnv.selfApk, target);
        PMSignBypass.enableSignBypassByHook();
        FPAHook.log0("FPA", "io redirect enabled from " + AppEnv.selfApk + " to " + target);
    }
}
