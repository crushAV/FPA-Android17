package fpa.core.signbypass;

import fpa.hook.AppEnv;

/** GOTBinder 引擎插件：唯一的 binder_safe 档位（数值 1）。 */
final class GotBinderBypassEngine implements SignBypassEngine {
    @Override public int id() { return AppEnv.BYPASS_ENGINE_GOTBINDER; }
    @Override public String name() { return "gotbinder"; }
    @Override public int defaultType() { return AppEnv.BYPASS_SIGN_SECCOMP; }

    @Override
    public boolean isTypeSupported(int type) {
        return type == AppEnv.BYPASS_SIGN_SECCOMP;
    }

    @Override public int coerceType(int type) { return defaultType(); }

    @Override
    public SignBypassLevel create(int type) {
        return isTypeSupported(type) ? new GotBinderSignBypass(type) : null;
    }
}
