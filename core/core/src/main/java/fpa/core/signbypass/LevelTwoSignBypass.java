package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * 等级 2：使用 dobby native IO 重定向实现签名绕过。
 */
class LevelTwoSignBypass extends BaseNativeSignBypass {
    @Override
    public void enable() throws Exception {
        boolean ok = NativeCalls.enable_io_redirect_dobby(AppEnv.selfApk, getRedirectTarget());
        FPAHook.log0("FPA", "io redirect(dobby) ok=" + ok + " " + AppEnv.selfApk + " -> " + getRedirectTarget());
        PMSignBypass.enableSignBypassByHook();
    }
}
