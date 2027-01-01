package fpa.core.signbypass;

import fpa.hook.AppEnv;

/** NPatch 引擎插件：0 off / 1 basic / 2 high / 3 extreme / 4 seccomp。 */
final class NpBypassEngine implements SignBypassEngine {
    @Override public int id() { return AppEnv.BYPASS_ENGINE_NPATCH; }
    @Override public String name() { return "npatch"; }
    @Override public int defaultType() { return AppEnv.BYPASS_SIGN_SECCOMP; }

    @Override
    public boolean isTypeSupported(int type) {
        return type >= AppEnv.BYPASS_SIGN_DISABLE && type <= AppEnv.BYPASS_SIGN_PLT;
    }

    @Override public int coerceType(int type) { return isTypeSupported(type) ? type : defaultType(); }

    @Override
    public SignBypassLevel create(int type) {
        return type == AppEnv.BYPASS_SIGN_DISABLE ? null : NpSignBypass.create(type);
    }
}
