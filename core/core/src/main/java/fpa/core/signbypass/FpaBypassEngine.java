package fpa.core.signbypass;

import fpa.hook.AppEnv;

/** FPA 引擎插件：0 none / 1 seccomp / 2 hook(dobby) / 3 mix / 5 strong。 */
final class FpaBypassEngine implements SignBypassEngine {
    @Override public int id() { return AppEnv.BYPASS_ENGINE_FPA; }
    @Override public String name() { return "fpa"; }
    @Override public int defaultType() { return AppEnv.BYPASS_SIGN_SECCOMP; }

    @Override
    public boolean isTypeSupported(int type) {
        return (type >= AppEnv.BYPASS_SIGN_DISABLE && type <= AppEnv.BYPASS_SIGN_MIX)
                || type == AppEnv.BYPASS_SIGN_STRONG;
    }

    @Override public int coerceType(int type) { return isTypeSupported(type) ? type : defaultType(); }

    @Override
    public SignBypassLevel create(int type) {
        return switch (type) {
            case AppEnv.BYPASS_SIGN_SECCOMP -> new LevelOneSignBypass();
            case AppEnv.BYPASS_SIGN_HOOK -> new LevelTwoSignBypass();
            case AppEnv.BYPASS_SIGN_MIX -> new MixSignBypass();
            case AppEnv.BYPASS_SIGN_STRONG -> new StrongSignBypass();
            default -> null;
        };
    }
}
