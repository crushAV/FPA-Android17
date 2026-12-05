package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.hook.AppEnv;

/**
 * 等级 2：使用 dobby native IO 重定向实现签名绕过。
 */
class LevelTwoSignBypass extends BaseNativeSignBypass {
    @Override
    public void enable() throws Exception {
        NativeCalls.enable_io_redirect_dobby(AppEnv.selfApk, getRedirectTarget());
        PMSignBypass.enableSignBypassByHook();
    }
}
