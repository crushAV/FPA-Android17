package fpa.core.signbypass;

import fpa.hook.AppEnv;

/** XPatch 引擎插件：1 seccomp / 2 dobby / 3 mix / 4 plt。 */
final class XpBypassEngine implements SignBypassEngine {
    @Override public int id() { return AppEnv.BYPASS_ENGINE_XPATCH; }
    @Override public String name() { return "xpatch"; }
    @Override public int defaultType() { return AppEnv.BYPASS_SIGN_SECCOMP; }

    @Override
    public boolean isTypeSupported(int type) {
        return type >= AppEnv.BYPASS_SIGN_SECCOMP && type <= AppEnv.BYPASS_SIGN_PLT;
    }

    @Override public int coerceType(int type) { return isTypeSupported(type) ? type : defaultType(); }

    @Override
    public SignBypassLevel create(int type) {
        return isTypeSupported(type) ? XpSignBypass.create(type) : null;
    }
}
